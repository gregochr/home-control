package org.gregochr.home.platform.core.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Each {@link Exchange} case, against a JDK HTTP server on 127.0.0.1. Every wait is on a latch or a deadline. */
class DeadlineExchangeTest {

    private static final long CAP = 10;
    private static final Duration SHORT = Duration.ofMillis(200);

    private final Clock clock = Clock.systemUTC();
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch stallStarted = new CountDownLatch(1);
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicInteger stalledPort = new AtomicInteger();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private HttpServer server;
    private HttpClient client;
    private DeadlineExchange exchange;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(executor);
        server.createContext("/answer", this::answer);
        server.createContext("/big", this::tooBig);
        server.createContext("/stall", this::stallTheBody);
        server.createContext("/hang", this::hang);
        server.createContext("/port", this::port);
        server.start();
        client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(TestPatience.NETWORK).build();
        exchange = new DeadlineExchange(client, clock, CAP);
    }

    @AfterEach
    void stopServer() {
        release.countDown();
        client.shutdownNow();
        server.stop(0);
        executor.shutdownNow();
    }

    private void answer(HttpExchange http) throws IOException {
        requests.incrementAndGet();
        byte[] body = "hello".getBytes(StandardCharsets.UTF_8);
        http.getResponseHeaders().add("X-Test", "yes");
        http.sendResponseHeaders(200, body.length);
        try (OutputStream out = http.getResponseBody()) {
            out.write(body);
        }
    }

    private void tooBig(HttpExchange http) throws IOException {
        byte[] body = new byte[100];
        Arrays.fill(body, (byte) 'x');
        http.sendResponseHeaders(207, body.length);
        try (OutputStream out = http.getResponseBody()) {
            out.write(body);
        }
    }

    private void stallTheBody(HttpExchange http) throws IOException {
        stalledPort.set(http.getRemoteAddress().getPort());
        http.sendResponseHeaders(200, 100);
        OutputStream out = http.getResponseBody();
        out.write("abc".getBytes(StandardCharsets.UTF_8));
        out.flush();
        stallStarted.countDown();
        awaitRelease();
        http.close();
    }

    private void hang(HttpExchange http) throws IOException {
        stallStarted.countDown();
        awaitRelease();
        http.close();
    }

    private void port(HttpExchange http) throws IOException {
        byte[] body = Integer.toString(http.getRemoteAddress().getPort()).getBytes(StandardCharsets.UTF_8);
        http.sendResponseHeaders(200, body.length);
        try (OutputStream out = http.getResponseBody()) {
            out.write(body);
        }
    }

    private void awaitRelease() {
        try {
            release.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private HttpRequest.Builder get(String path) {
        return get(server.getAddress().getPort(), path);
    }

    private static HttpRequest.Builder get(int port, String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
    }

    private Instant generous() {
        return clock.instant().plus(TestPatience.NETWORK);
    }

    private Instant soon() {
        return clock.instant().plus(SHORT);
    }

    @Test
    void anAnswerCarriesTheStatusTheHeadersAndTheBody() throws Exception {
        Exchange result = exchange.send(get("/answer"), generous());

        assertThat(result).isInstanceOfSatisfying(Exchange.Answered.class, answered -> {
            assertThat(answered.status()).isEqualTo(200);
            assertThat(answered.headers().firstValue("X-Test")).contains("yes");
            assertThat(new String(answered.body(), StandardCharsets.UTF_8)).isEqualTo("hello");
        });
    }

    @Test
    void theRequestIsSentOnceAndItsOwnTimeoutIsTheTimeLeft() throws Exception {
        HttpRequest.Builder request = get("/answer");

        exchange.send(request, generous());

        assertThat(requests).hasValue(1);
        assertThat(request.build().timeout()).hasValueSatisfying(timeout ->
            assertThat(timeout).isBetween(Duration.ofSeconds(1), TestPatience.NETWORK));
    }

    @Test
    void aBodyOverTheCapIsTooLargeWithTheStatusAndTheLimit() throws Exception {
        assertThat(exchange.send(get("/big"), generous())).isEqualTo(new Exchange.TooLarge(207, CAP));
    }

    @Test
    void aRefusedConnectionIsConnectRefusedBeforeAnyResponse() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }

        Exchange result = exchange.send(get(closedPort, "/answer"), generous());

        assertThat(result).isInstanceOfSatisfying(Exchange.Failed.class, failed -> {
            assertThat(failed.kind()).isEqualTo(FailureKind.CONNECT_REFUSED);
            assertThat(failed.responseStarted()).isFalse();
        });
    }

    @Test
    void aConnectionClosedBeforeAnyResponseIsAResetThatHadNotStarted() throws Exception {
        try (RawServer raw = RawServer.start(Socket::close)) {
            Exchange result = exchange.send(get(raw.port(), "/answer"), generous());

            assertThat(result).isInstanceOfSatisfying(Exchange.Failed.class, failed -> {
                assertThat(failed.kind()).isEqualTo(FailureKind.RESET);
                assertThat(failed.responseStarted()).isFalse();
            });
        }
    }

    @Test
    void aConnectionClosedInTheMiddleOfTheBodyIsAResetThatHadStarted() throws Exception {
        try (RawServer raw = RawServer.start(socket -> {
            socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\nabc"
                .getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().flush();
            socket.close();
        })) {
            Exchange result = exchange.send(get(raw.port(), "/answer"), generous());

            assertThat(result).isInstanceOfSatisfying(Exchange.Failed.class, failed -> {
                assertThat(failed.kind()).isEqualTo(FailureKind.RESET);
                assertThat(failed.responseStarted()).isTrue();
            });
        }
    }

    @Test
    void aBodyThatStallsIsTimedOutAtTheDeadline() throws Exception {
        assertThat(exchange.send(get("/stall"), soon())).isEqualTo(new Exchange.TimedOut());
        assertThat(stallStarted.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void aResponseThatNeverStartsIsTimedOutAtTheDeadline() throws Exception {
        assertThat(exchange.send(get("/hang"), soon())).isEqualTo(new Exchange.TimedOut());
    }

    @Test
    void theCallAfterATimeoutOpensANewConnection() throws Exception {
        assertThat(exchange.send(get("/stall"), soon())).isEqualTo(new Exchange.TimedOut());
        assertThat(stallStarted.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();

        Exchange next = exchange.send(get("/port"), generous());

        assertThat(next).isInstanceOfSatisfying(Exchange.Answered.class, answered -> {
            int port = Integer.parseInt(new String(answered.body(), StandardCharsets.UTF_8));
            assertThat(port).isNotEqualTo(stalledPort.get());
        });
    }

    @Test
    void aLimitThatHasPassedIsTimedOutWithoutSendingAnything() throws Exception {
        ManualClock manual = new ManualClock();
        DeadlineExchange atTheLimit = new DeadlineExchange(client, manual, CAP);

        assertThat(atTheLimit.send(get("/answer"), manual.instant())).isEqualTo(new Exchange.TimedOut());
        assertThat(atTheLimit.send(get("/answer"), manual.instant().minusSeconds(1)))
            .isEqualTo(new Exchange.TimedOut());
        assertThat(requests).hasValue(0);
    }

    @Test
    void aThreadInterruptedWhileItWaitsGetsTheInterruptionBack() throws Exception {
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> exchange.send(get("/hang"), generous())).isInstanceOf(InterruptedException.class);
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void aTimeBudgetIsUsedAsItIsWithoutReadingAnyClock() throws Exception {
        Exchange answered = exchange.send(get("/answer"), TestPatience.NETWORK);

        assertThat(answered).isInstanceOfSatisfying(Exchange.Answered.class,
            a -> assertThat(new String(a.body(), StandardCharsets.UTF_8)).isEqualTo("hello"));
        assertThat(exchange.send(get("/hang"), SHORT)).isEqualTo(new Exchange.TimedOut());
    }

    @Test
    void aBudgetThatIsZeroOrNegativeIsTimedOutWithoutSendingAnything() throws Exception {
        assertThat(exchange.send(get("/answer"), Duration.ZERO)).isEqualTo(new Exchange.TimedOut());
        assertThat(exchange.send(get("/answer"), Duration.ofNanos(-1))).isEqualTo(new Exchange.TimedOut());
        assertThat(requests).hasValue(0);
    }

    @Test
    void aBudgetThatIsOneNanosecondIsAttemptedAndTimesOut() throws Exception {
        assertThat(exchange.send(get("/hang"), Duration.ofNanos(1))).isEqualTo(new Exchange.TimedOut());
    }

    @Test
    void aBodyCapThatIsZeroOrNegativeIsRejected() {
        assertThatThrownBy(() -> new DeadlineExchange(client, clock, 0)).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("maxBodyBytes must be positive: 0");
        assertThatThrownBy(() -> new DeadlineExchange(client, clock, -5)).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("maxBodyBytes must be positive: -5");
        assertThat(new DeadlineExchange(client, clock, 1)).isNotNull();
    }

    @Test
    void itNeedsAClientAndAClock() {
        assertThatThrownBy(() -> new DeadlineExchange(null, clock, CAP)).isInstanceOf(NullPointerException.class)
            .hasMessage("client");
        assertThatThrownBy(() -> new DeadlineExchange(client, null, CAP)).isInstanceOf(NullPointerException.class)
            .hasMessage("clock");
    }

    /** What a raw server does with each connection it accepts. */
    @FunctionalInterface
    private interface Handler {
        void handle(Socket socket) throws IOException;
    }

    /** A server that speaks just enough, or too little, of HTTP: it answers every connection with its handler. */
    private static final class RawServer implements AutoCloseable {
        private final ServerSocket socket;
        private final Thread acceptor;
        private volatile IOException lastFailure;

        private RawServer(ServerSocket socket, Handler handler) {
            this.socket = socket;
            this.acceptor = Thread.ofVirtual().start(() -> {
                while (!socket.isClosed()) {
                    serveOne(handler);
                }
            });
        }

        private void serveOne(Handler handler) {
            try {
                handler.handle(socket.accept());
            } catch (IOException e) {
                // The test closed the socket, or the client went away: either way this connection is over.
                lastFailure = e;
            }
        }

        static RawServer start(Handler handler) throws IOException {
            return new RawServer(new ServerSocket(0, 50, InetAddress.getLoopbackAddress()), handler);
        }

        int port() {
            return socket.getLocalPort();
        }

        @Override
        public void close() throws IOException {
            socket.close();
            acceptor.interrupt();
        }
    }
}
