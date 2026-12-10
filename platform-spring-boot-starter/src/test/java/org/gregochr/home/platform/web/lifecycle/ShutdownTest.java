package org.gregochr.home.platform.web.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.web.endpoint.CommandResponses;
import org.gregochr.home.platform.web.fixture.FakeLampExecutor;
import org.gregochr.home.platform.web.fixture.SseClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Shutdown on a real server with a real scheduler: waiting requests and event streams are answered or ended, and
 * the context closes inside the phase timeout even when a device call ignores interruption.
 */
@Tag("spring")
class ShutdownTest {

    private static final String PROBLEM = "urn:home-control:problem:";

    private final List<ReadinessState> readiness = new ArrayList<>();
    private final HttpClient http = HttpClient.newHttpClient();
    private ConfigurableApplicationContext context;
    private FakeLampExecutor.Hold gate;

    @AfterEach
    void stop() {
        if (gate != null) {
            gate.release();
        }
        if (context != null) {
            context.close();
        }
    }

    private int start() {
        ApplicationListener<AvailabilityChangeEvent<ReadinessState>> listener =
            event -> readiness.add(event.getState());
        context = new SpringApplicationBuilder(ShutdownApplication.class)
            .properties("server.port=0", "home.shutdown-drain=200ms", "spring.main.banner-mode=off")
            .listeners(listener).run();
        return Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));
    }

    private URI uri(int port, String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private HttpResponse<String> post(int port, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(uri(port, path)).POST(HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString());
    }

    private CompletableFuture<HttpResponse<String>> waitOn(int port, String path) {
        return http.sendAsync(HttpRequest.newBuilder(uri(port, path)).header("Prefer", "wait=10").build(),
            HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void shutdownAnswersEveryWaitEndsEveryStreamAndFinishesQuickly() throws Exception {
        int port = start();
        CommandQueues queues = context.getBean(CommandQueues.class);
        gate = context.getBean(FakeLampExecutor.class).hold();
        try (SseClient stream = SseClient.open(port, null)) {
            assertThat(stream.status()).isEqualTo(200);
            stream.nextEvent();

            String running = JsonPath.read(post(port, "/v1/lamps/desk/on").body(), "$.commandId");
            assertThat(gate.awaitStarted()).isTrue();
            String queued = JsonPath.read(post(port, "/v1/lamps/desk/brighten").body(), "$.commandId");
            CompletableFuture<HttpResponse<String>> runningWait = waitOn(port, "/v1/commands/" + running);
            CompletableFuture<HttpResponse<String>> queuedWait = waitOn(port, "/v1/commands/" + queued);
            CommandResponses responses = context.getBean(CommandResponses.class);
            await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(5)).atMost(TestPatience.NETWORK)
                .until(() -> responses.pendingWaits() == 2);

            long started = System.nanoTime();
            context.close();
            // A bound the shutdown itself promises (its own budget), not a wait: not patience.
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));

            HttpResponse<String> runningAnswer = runningWait.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
            assertThat(runningAnswer.statusCode()).isEqualTo(503);
            assertThat(JsonPath.<String>read(runningAnswer.body(), "$.type")).isEqualTo(PROBLEM + "shutting-down");
            assertThat(runningAnswer.headers().firstValue("Retry-After")).hasValue("5");
            HttpResponse<String> queuedAnswer = queuedWait.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
            assertThat(queuedAnswer.statusCode()).isEqualTo(409);
            assertThat(JsonPath.<String>read(queuedAnswer.body(), "$.type")).isEqualTo(PROBLEM + "stale");
            await().atMost(TestPatience.NETWORK).until(stream::ended);
            assertThat(stream.failure()).isNull();
            assertThat(queues.abandonedWorkers()).isEmpty();
        }
        assertThat(readiness).contains(ReadinessState.REFUSING_TRAFFIC);
    }

    @Test
    void aPostWaitingForTheCommandItStartedIsAnswered503WhenShutdownAbandonsIt() throws Exception {
        int port = start();
        gate = context.getBean(FakeLampExecutor.class).hold();
        CompletableFuture<HttpResponse<String>> waiting = http.sendAsync(
            HttpRequest.newBuilder(uri(port, "/v1/lamps/desk/on")).header("Prefer", "wait=10")
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(gate.awaitStarted()).isTrue();
        CommandResponses responses = context.getBean(CommandResponses.class);
        await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(5)).atMost(TestPatience.NETWORK)
            .until(() -> responses.pendingWaits() == 1);

        context.close();

        HttpResponse<String> answer = waiting.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        assertThat(answer.statusCode()).isEqualTo(503);
        assertThat(JsonPath.<String>read(answer.body(), "$.type")).isEqualTo(PROBLEM + "shutting-down");
        assertThat(answer.headers().firstValue("Retry-After")).hasValue("5");
    }

    @Test
    void aDeviceCallThatIgnoresInterruptionIsAbandonedAndShutdownStillFinishes() throws Exception {
        int port = start();
        CommandQueues queues = context.getBean(CommandQueues.class);
        gate = context.getBean(FakeLampExecutor.class).holdIgnoringInterrupts();
        String running = JsonPath.read(post(port, "/v1/lamps/hall/on").body(), "$.commandId");
        assertThat(gate.awaitStarted()).isTrue();
        CompletableFuture<HttpResponse<String>> runningWait = waitOn(port, "/v1/commands/" + running);
        CommandResponses responses = context.getBean(CommandResponses.class);
        await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(5)).atMost(TestPatience.NETWORK)
            .until(() -> responses.pendingWaits() == 1);

        long started = System.nanoTime();
        context.close();
        // A bound the shutdown itself promises (its own budget), not a wait: not patience.
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));

        assertThat(runningWait.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS).statusCode()).isEqualTo(503);
        assertThat(queues.abandonedWorkers()).hasSize(1);
    }

    @Test
    void theShutdownPhaseTimeoutDefaultIsFiveSeconds() {
        start();
        assertThat(context.getEnvironment().getProperty("spring.lifecycle.timeout-per-shutdown-phase"))
            .isEqualTo("5s");
        assertThat(context.getEnvironment().getProperty("home.shutdown-drain")).isEqualTo("200ms");
    }
}
