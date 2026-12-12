package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.testing.FakeService;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/**
 * The client against a stand-in service on loopback: the request on the wire, and every way a read can go wrong. The
 * deadline is short so the tests that wait for one are quick; each is judged by its result, never by timing.
 */
class ServiceClientTest {

    private static final Duration SHORT = Duration.ofMillis(300);

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final FakeService service = start();
    private final Logger log = (Logger) LoggerFactory.getLogger(ServiceClient.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    private static FakeService start() {
        try {
            return new FakeService();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @AfterEach
    void stop() {
        log.detachAppender(appender);
        service.close();
        executor.close();
    }

    private ServiceClient client(Duration deadline) {
        return client(service.base(), deadline);
    }

    private ServiceClient client(URI base, Duration deadline) {
        appender.start();
        log.addAppender(appender);
        log.setLevel(Level.DEBUG);
        HttpClient http = ServiceClient.httpClient(executor, TestPatience.SOCKET);
        return new ServiceClient("sonos", base, http, deadline);
    }

    @Test
    void theRequestOnTheWireIsAPlainHttp11GetWithTheClientIdAndNoOrigin() {
        service.script(request -> FakeService.json(200, "{\"ok\":true}"));

        Read<JsonNode> read = client(TestPatience.SOCKET).get("/v1/state", "state");

        assertThat(read).isInstanceOf(Read.Got.class);
        FakeService.Request request = service.requests().getFirst();
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.path()).isEqualTo("/v1/state");
        assertThat(request.headers()).containsEntry("x-client-id", "admin").containsEntry("accept",
            "application/json").doesNotContainKeys("origin", "upgrade", "http2-settings", "authorization", "cookie");
    }

    @Test
    void aJsonBodyIsParsed() {
        service.script(request -> FakeService.json(200, "{\"resources\":{\"a\":1}}"));

        Read<JsonNode> read = client(TestPatience.SOCKET).get("/v1/state", "state");

        assertThat(((Read.Got<JsonNode>) read).value().path("resources").path("a").asInt()).isEqualTo(1);
    }

    @Test
    void aBodyThatIsNotJsonIsBadJson() {
        service.script(request -> FakeService.json(200, "<html>"));

        assertThat(client(TestPatience.SOCKET).get("/v1/state", "state"))
            .isEqualTo(new Read.Missing<>(Read.BAD_JSON));
    }

    @Test
    void anEmptyBodyIsBadJson() {
        service.script(request -> FakeService.status(200));

        assertThat(client(TestPatience.SOCKET).get("/v1/state", "state"))
            .isEqualTo(new Read.Missing<>(Read.BAD_JSON));
    }

    @Test
    void aDocumentNestedTooDeepIsBadJson() {
        String deep = "[".repeat(ServiceClient.MAX_DEPTH + 2) + "]".repeat(ServiceClient.MAX_DEPTH + 2);
        service.script(request -> FakeService.json(200, deep));

        assertThat(client(TestPatience.SOCKET).get("/v1/state", "state"))
            .isEqualTo(new Read.Missing<>(Read.BAD_JSON));
    }

    @Test
    void aDocumentNestedExactlyAsDeepAsAllowedIsRead() {
        String deep = "[".repeat(ServiceClient.MAX_DEPTH) + "]".repeat(ServiceClient.MAX_DEPTH);
        service.script(request -> FakeService.json(200, deep));

        assertThat(client(TestPatience.SOCKET).get("/v1/state", "state")).isInstanceOf(Read.Got.class);
    }

    @Test
    void anyStatusButTwoHundredIsItsOwnReason() {
        service.script(request -> FakeService.json(403, "{\"type\":\"forbidden-origin\"}"));
        assertThat(client(TestPatience.SOCKET).get("/v1/state", "state"))
            .isEqualTo(new Read.Missing<>("status 403"));
        service.script(request -> FakeService.json(503, "{\"type\":\"device-offline\"}"));
        assertThat(client(TestPatience.SOCKET).get("/v1/catalogue", "catalogue"))
            .isEqualTo(new Read.Missing<>("status 503"));
        service.script(request -> FakeService.json(204, "{}"));
        assertThat(client(TestPatience.SOCKET).get("/v1/state", "state"))
            .isEqualTo(new Read.Missing<>("status 204"));
    }

    @Test
    void aRedirectIsNotFollowed() {
        service.script(request -> FakeService.status(302));

        assertThat(client(TestPatience.SOCKET).get("/v1/state", "state"))
            .isEqualTo(new Read.Missing<>("status 302"));
        assertThat(service.requests()).hasSize(1);
    }

    @Test
    void aHealthBodyIsTheAnswerAtTwoHundredAndAtFiveHundredAndThree() {
        service.script(request -> FakeService.json(503, "{\"status\":\"DOWN\"}"));
        assertThat(client(TestPatience.SOCKET).getHealth("/actuator/health")).isInstanceOf(Read.Got.class);
        service.script(request -> FakeService.json(200, "{\"status\":\"UP\"}"));
        assertThat(client(TestPatience.SOCKET).getHealth("/actuator/health")).isInstanceOf(Read.Got.class);
        service.script(request -> FakeService.json(500, "{\"status\":\"DOWN\"}"));
        assertThat(client(TestPatience.SOCKET).getHealth("/actuator/health"))
            .isEqualTo(new Read.Missing<>("status 500"));
    }

    @Test
    void aStateReadDoesNotTakeAFiveHundredAndThreeAsAnAnswer() {
        service.script(request -> FakeService.json(503, "{\"status\":\"DOWN\"}"));

        assertThat(client(TestPatience.SOCKET).get("/v1/state", "state"))
            .isEqualTo(new Read.Missing<>("status 503"));
    }

    @Test
    void aBodyOfExactlyTheCapIsRead() {
        int cap = (int) ServiceClient.MAX_BODY_BYTES;
        service.script(request -> exchange -> {
            byte[] body = new byte[cap];
            Arrays.fill(body, (byte) ' ');
            exchange.sendResponseHeaders(200, cap);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });

        // All spaces is not JSON, but it was read whole: the reason is bad-json and not too-large.
        assertThat(client(TestPatience.SOCKET).get("/v1/state", "state"))
            .isEqualTo(new Read.Missing<>(Read.BAD_JSON));
    }

    @Test
    void aBodyOneByteOverTheCapIsTooLarge() {
        service.script(request -> FakeService.bodyOf(200, (int) ServiceClient.MAX_BODY_BYTES + 1));

        assertThat(client(TestPatience.SOCKET).get("/v1/state", "state"))
            .isEqualTo(new Read.Missing<>(Read.TOO_LARGE));
    }

    @Test
    void aBodyThatTricklesIsATimeoutBecauseTheDeadlineCoversTheBody() {
        service.script(request -> service.trickle());

        assertThat(client(SHORT).get("/v1/state", "state")).isEqualTo(new Read.Missing<>(Read.TIMEOUT));
    }

    @Test
    void headersThatNeverComeAreATimeout() {
        service.script(request -> service.hold());

        assertThat(client(SHORT).get("/v1/state", "state")).isEqualTo(new Read.Missing<>(Read.TIMEOUT));
    }

    @Test
    void aServiceThatIsNotListeningIsUnreachable() throws IOException {
        // A port that was just listened on and closed is refused at once on macOS and on Linux. (A socket that is only
        // bound is refused on Linux but silently dropped on macOS, so a connect to it waits out the kernel's retries,
        // about 8 s, and can cross the 20 s deadline under load.) The only honest way to get a refusal on both is a
        // port that has been released, so there is a tiny window in which another process could take it; the test
        // does not hold the port, and a connect that did reach something else would fail the assertion, never pass it.
        int port;
        try (ServerSocket listening = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = listening.getLocalPort();
        }
        URI unopened = URI.create("http://127.0.0.1:" + port);

        assertThat(client(unopened, TestPatience.SOCKET).get("/v1/state", "state"))
            .isEqualTo(new Read.Missing<>(Read.UNREACHABLE));
    }

    @Test
    void aConnectionThatIsClosedWithoutAnAnswerIsRefused() {
        service.script(request -> exchange -> exchange.close());

        assertThat(client(TestPatience.SOCKET).get("/v1/state", "state"))
            .isEqualTo(new Read.Missing<>(Read.UNREACHABLE));
    }

    @Test
    void aFailedReadIsLoggedWithTheServiceTheKindAndTheReasonOnly() {
        service.script(request -> FakeService.json(500, "{\"secret\":\"a body that must not be logged\"}"));

        client(TestPatience.SOCKET).get("/v1/state", "state");

        assertThat(appender.list).hasSize(1);
        ILoggingEvent event = appender.list.getFirst();
        assertThat(event.getLevel()).isEqualTo(Level.INFO);
        assertThat(event.getFormattedMessage()).isEqualTo("The sonos state read failed: status 500");
        assertThat(event.getFormattedMessage()).doesNotContain("secret").doesNotContain("127.0.0.1");
    }

    @Test
    void aServiceThatStaysDownIsOneInfoLineAndTheRestAreDebug() {
        service.script(request -> FakeService.json(500, "{}"));
        ServiceClient client = client(TestPatience.SOCKET);

        client.get("/v1/state", "state");
        client.get("/v1/state", "state");
        client.get("/v1/state", "state");

        assertThat(appender.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.INFO, Level.DEBUG,
            Level.DEBUG);
    }

    @Test
    void theChangeOfStateIsLoggedOnceEachWayAndOnlyThen() {
        AtomicBoolean down = new AtomicBoolean(true);
        service.script(request -> down.get() ? FakeService.json(500, "{}") : FakeService.json(200, "{}"));
        ServiceClient client = client(TestPatience.SOCKET);

        client.get("/v1/state", "state");
        down.set(false);
        client.get("/v1/state", "state");
        client.get("/v1/state", "state");
        down.set(true);
        client.get("/v1/state", "state");

        assertThat(appender.list).extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
            .containsExactly(tuple(Level.INFO, "The sonos state read failed: status 500"),
                tuple(Level.INFO, "The sonos state read works again"),
                tuple(Level.INFO, "The sonos state read failed: status 500"));
    }

    @Test
    void eachKindOfReadHasItsOwnState() {
        service.script(request -> request.path().equals("/v1/state") ? FakeService.json(500, "{}")
            : FakeService.json(200, "{}"));
        ServiceClient client = client(TestPatience.SOCKET);

        client.get("/v1/state", "state");
        client.get("/v1/catalogue", "catalogue");
        client.get("/v1/state", "state");

        assertThat(appender.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.INFO, Level.DEBUG);
    }

    @Test
    void aReadThatWorkedLogsNothing() {
        service.script(request -> FakeService.json(200, "{}"));

        client(TestPatience.SOCKET).get("/v1/state", "state");

        assertThat(appender.list).isEmpty();
    }

    @Test
    void theHttpClientIsHttp11WithTheGivenConnectTimeoutAndExecutor() {
        HttpClient http = ServiceClient.httpClient(executor, TestPatience.SOCKET);

        assertThat(http.version()).isEqualTo(HttpClient.Version.HTTP_1_1);
        assertThat(http.connectTimeout()).contains(TestPatience.SOCKET);
        assertThat(http.executor()).contains(executor);
        assertThat(http.followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
    }

    @Test
    void anInterruptedReadIsATimeoutAndKeepsTheInterrupt() throws InterruptedException {
        service.script(request -> service.hold());
        ServiceClient client = client(TestPatience.SOCKET);
        AtomicReference<Read<JsonNode>> result = new AtomicReference<>();
        AtomicBoolean interrupted = new AtomicBoolean();
        Thread reader = Thread.ofVirtual().start(() -> {
            result.set(client.get("/v1/state", "state"));
            interrupted.set(Thread.currentThread().isInterrupted());
        });
        service.awaitRequests(1);

        reader.interrupt();
        reader.join(TestPatience.NETWORK);

        assertThat(result.get()).isEqualTo(new Read.Missing<>(Read.TIMEOUT));
        assertThat(interrupted.get()).isTrue();
    }
}
