package org.gregochr.home.deck.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.deck.companion.PushResult;
import org.gregochr.home.deck.testing.FakeCompanionServer;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * The whole call, composed as production composes it (the real request factory and the real JDK client) against a
 * stand-in Companion on loopback: statuses, the exact bytes on the wire, and every way an exchange can go wrong.
 * Deadlines are short, so the tests that wait for one are quick; each is judged by its result, never by timing.
 */
@Tag("spring")
class CompanionHttpTest {

    private static final Duration SHORT = Duration.ofMillis(300);

    private final FakeCompanionServer server = start();
    private final DeadlineRequestFactory factory = new DeadlineRequestFactory(Clock.systemUTC(), System::nanoTime,
        Duration.ofSeconds(2), Duration.ofSeconds(60));

    private static FakeCompanionServer start() {
        try {
            return new FakeCompanionServer();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @AfterEach
    void stop() {
        factory.close();
        server.close();
    }

    private RestCompanionApi api(String base) {
        return new RestCompanionApi(RestClient.builder().requestFactory(factory).baseUrl(base).build());
    }

    private PushResult set(String name, String value, Duration deadline) {
        return api(server.base().toString()).set(name, value, Deadline.after(System::nanoTime, deadline));
    }

    private PushResult set(String value) {
        return set("hue_link", value, Duration.ofSeconds(10));
    }

    @Test
    void theRequestOnTheWireIsAPlainHttp11PostWithTheUtf8BodyAndNothingElse() {
        server.script(request -> FakeCompanionServer.status(200));

        PushResult result = set("sonos_room_lounge_track", "Sigur Rós – Hoppípolla", Duration.ofSeconds(10));

        assertThat(result).isEqualTo(new PushResult.Ok(200));
        FakeCompanionServer.Request request = server.requests().getFirst();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/api/custom-variable/sonos_room_lounge_track/value");
        assertThat(request.headers()).containsEntry("content-type", "text/plain;charset=UTF-8")
            .doesNotContainKeys("origin", "upgrade", "http2-settings", "authorization");
        assertThat(new String(request.body(), StandardCharsets.UTF_8)).isEqualTo("Sigur Rós – Hoppípolla");
    }

    @Test
    void anEmptyValueIsAnEmptyBody() {
        assertThat(set("deck_last_error", "", Duration.ofSeconds(10))).isEqualTo(new PushResult.Ok(200));

        assertThat(server.requests().getFirst().body()).isEmpty();
    }

    @Test
    void everyStatusBecomesItsResult() {
        server.script(request -> FakeCompanionServer.status(204));
        assertThat(set("1")).isEqualTo(new PushResult.Ok(204));
        server.script(request -> FakeCompanionServer.status(404));
        assertThat(set("1")).isEqualTo(new PushResult.Missing());
        server.script(request -> FakeCompanionServer.status(400));
        assertThat(set("1")).isEqualTo(new PushResult.Rejected(400));
        server.script(request -> FakeCompanionServer.status(500));
        assertThat(set("1")).isEqualTo(new PushResult.Down("status-500"));
        server.script(request -> FakeCompanionServer.status(503));
        assertThat(set("1")).isEqualTo(new PushResult.Down("status-503"));
    }

    @Test
    void aRedirectIsNotFollowedAndMeansCompanionIsDown() {
        server.script(request -> FakeCompanionServer.status(302));

        assertThat(set("1")).isEqualTo(new PushResult.Down("status-302"));
        assertThat(server.requests()).hasSize(1);
    }

    @Test
    void aBodyThatTricklesIsDownAtTheDeadlineBecauseTheDeadlineCoversTheBody() {
        server.script(request -> server.trickle());

        assertThat(set("hue_link", "1", SHORT)).isEqualTo(new PushResult.Down("timeout"));
    }

    @Test
    void anAnswerThatNeverComesIsDownAtTheDeadline() {
        server.script(request -> server.hold());

        assertThat(set("hue_link", "1", SHORT)).isEqualTo(new PushResult.Down("timeout"));
    }

    @Test
    void theDeadlineOfTheCallIsHonouredOverTheFactorysOwn() {
        server.script(request -> server.hold());

        PushResult result = set("hue_link", "1", SHORT);

        assertThat(result).as("the factory's own deadline is 60 s, so this proves the caller's was used")
            .isEqualTo(new PushResult.Down("timeout"));
    }

    @Test
    void withNoDeadlineGivenTheFactorysOwnApplies() {
        server.script(request -> server.hold());
        try (DeadlineRequestFactory impatient = new DeadlineRequestFactory(Clock.systemUTC(), System::nanoTime,
                Duration.ofSeconds(2), SHORT)) {
            RestClient client = RestClient.builder().requestFactory(impatient).baseUrl(server.base().toString())
                .build();

            assertThatThrownBy(() -> client.post().uri("/api/custom-variable/{name}/value", "hue_link")
                .body(new byte[] {'1'}).exchange((request, response) -> response.getStatusCode().value()))
                .isInstanceOf(RestClientException.class).hasRootCauseInstanceOf(HttpTimeoutException.class);
        }
    }

    @Test
    void aRefusedPortIsDownAsConnectRefused() {
        String gone;
        try (FakeCompanionServer closed = start()) {
            gone = closed.base().toString();
        }

        PushResult result = api(gone).set("hue_link", "1", Deadline.after(System::nanoTime, Duration.ofSeconds(10)));

        assertThat(result).isEqualTo(new PushResult.Down("connect-refused"));
    }

    @Test
    void aConnectionThatIsClosedWithoutAnAnswerIsDown() {
        server.script(request -> FakeCompanionServer.hangUp());

        assertThat(set("1")).isInstanceOf(PushResult.Down.class);
    }

    @Test
    void aBodyOverTheCapIsDownAsTooLarge() {
        server.script(request -> FakeCompanionServer.bodyOf(200, 20_000));

        assertThat(set("1")).isEqualTo(new PushResult.Down("too-large"));
    }

    @Test
    void aBodyWithinTheCapIsTaken() {
        server.script(request -> FakeCompanionServer.bodyOf(200, 2_000));

        assertThat(set("1")).isEqualTo(new PushResult.Ok(200));
    }

    @Test
    void anInterruptedCallerKeepsItsInterruptFlagAndGetsNoAnswer() throws InterruptedException {
        server.script(request -> server.hold());
        AtomicReference<PushResult> result = new AtomicReference<>();
        AtomicBoolean stillInterrupted = new AtomicBoolean();
        Thread caller = new Thread(() -> {
            Thread.currentThread().interrupt();
            result.set(set("hue_link", "1", Duration.ofSeconds(10)));
            stillInterrupted.set(Thread.currentThread().isInterrupted());
        }, "interrupted-caller");

        caller.start();
        caller.join(Duration.ofSeconds(TestPatience.NETWORK_SECONDS));

        assertThat(caller.isAlive()).isFalse();
        assertThat(result.get()).as("an interrupt is not a failure of Companion").isEqualTo(
            new PushResult.Interrupted());
        assertThat(stillInterrupted).isTrue();
    }

    @Test
    void theRawRequestAndResponseExposeWhatSpringReads() throws IOException {
        server.script(request -> FakeCompanionServer.bodyOf(200, 3));
        ClientHttpRequest request = factory.createRequest(
            server.base().resolve("/x"), HttpMethod.POST);
        request.getBody().write('1');
        request.getHeaders().add("Connection", "close");
        request.getHeaders().add("X-Probe", "yes");

        try (ClientHttpResponse response = request.execute()) {
            assertThat(request.getMethod()).isEqualTo(HttpMethod.POST);
            assertThat(request.getURI().getPath()).isEqualTo("/x");
            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getStatusText()).isEmpty();
            assertThat(response.getHeaders().getFirst("Content-Length")).isEqualTo("3");
            assertThat(response.getBody().readAllBytes()).hasSize(3);
        }
        assertThat(server.requests().getFirst().headers()).containsEntry("x-probe", "yes");
    }

    @Test
    void closingTheFactoryEndsItsConnectionsAndLaterCallsAreDown() {
        factory.close();

        assertThat(set("1")).isInstanceOf(PushResult.Down.class);
    }
}
