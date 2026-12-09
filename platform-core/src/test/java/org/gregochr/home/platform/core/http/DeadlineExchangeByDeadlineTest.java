package org.gregochr.home.platform.core.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * {@link DeadlineExchange#send(HttpRequest.Builder, Deadline)}: the time left is read from the deadline once, so a
 * retry on the same deadline gets only what remains and a step of the wall clock changes nothing. The server is a
 * JDK HTTP server on 127.0.0.1 that answers at once.
 */
class DeadlineExchangeByDeadlineTest {

    private final AtomicInteger requests = new AtomicInteger();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private HttpServer server;
    private HttpClient client;
    private DeadlineExchange exchange;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(executor);
        server.createContext("/answer", this::answer);
        server.start();
        client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(TestPatience.NETWORK).build();
        exchange = new DeadlineExchange(client, new ManualClock(), 10);
    }

    @AfterEach
    void stopServer() {
        client.shutdownNow();
        server.stop(0);
        executor.shutdownNow();
    }

    private void answer(HttpExchange http) throws IOException {
        requests.incrementAndGet();
        byte[] body = "hello".getBytes(StandardCharsets.UTF_8);
        http.sendResponseHeaders(200, body.length);
        try (OutputStream out = http.getResponseBody()) {
            out.write(body);
        }
    }

    private HttpRequest.Builder get() {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/answer"));
    }

    @Test
    void aDeadlineIsReadOnceAndTheTimeLeftIsUsedAsItWasRead() throws Exception {
        AtomicLong reads = new AtomicLong();
        long base = 7_000_000_000L;
        LongSupplier advancingOnEveryRead = () -> base + Duration.ofSeconds(reads.incrementAndGet()).toNanos();
        Deadline deadline = Deadline.at(advancingOnEveryRead, base + Duration.ofSeconds(10).toNanos());
        HttpRequest.Builder request = get();

        Exchange answered = exchange.send(request, deadline);

        assertThat(answered).isInstanceOf(Exchange.Answered.class);
        assertThat(reads).hasValue(1);
        assertThat(request.build().timeout()).contains(Duration.ofSeconds(9));
    }

    @Test
    void aRetryOnTheSameDeadlineGetsOnlyWhatIsLeftOfIt() throws Exception {
        ManualTicker ticker = new ManualTicker();
        Deadline deadline = Deadline.after(ticker, Duration.ofSeconds(10));
        HttpRequest.Builder first = get();
        HttpRequest.Builder retry = get();

        assertThat(exchange.send(first, deadline)).isInstanceOf(Exchange.Answered.class);
        ticker.advance(Duration.ofSeconds(4));
        assertThat(exchange.send(retry, deadline)).isInstanceOf(Exchange.Answered.class);

        assertThat(first.build().timeout()).contains(Duration.ofSeconds(10));
        assertThat(retry.build().timeout()).contains(Duration.ofSeconds(6));
    }

    @Test
    void aDeadlineThatHasPassedIsTimedOutWithoutSendingAnythingWhateverTheWallClockDoes() throws Exception {
        ManualClock manual = new ManualClock();
        manual.coupleTicker(new ManualTicker());
        Deadline deadline = Deadline.after(manual.ticker(), Duration.ofSeconds(10));

        manual.advance(Duration.ofSeconds(5));
        manual.jumpTo(manual.instant().plus(Duration.ofHours(1)));
        assertThat(exchange.send(get(), deadline)).isInstanceOf(Exchange.Answered.class);
        manual.advance(Duration.ofSeconds(5));
        manual.jumpTo(manual.instant().minus(Duration.ofDays(1)));
        assertThat(exchange.send(get(), deadline)).isEqualTo(new Exchange.TimedOut());

        assertThat(requests).hasValue(1);
    }

    @Test
    void aDeadlineOneNanosecondAwayIsAttemptedWithAOneNanosecondTimeout() throws Exception {
        ManualTicker ticker = new ManualTicker();
        Deadline deadline = Deadline.after(ticker, Duration.ofSeconds(1));
        ticker.advance(Duration.ofSeconds(1).minusNanos(1));
        HttpRequest.Builder request = get();

        exchange.send(request, deadline);

        assertThat(request.build().timeout()).contains(Duration.ofNanos(1));
    }
}
