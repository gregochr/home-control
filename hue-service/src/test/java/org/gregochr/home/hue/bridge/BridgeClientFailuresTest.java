package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Every way a call can fail to reach the bridge, end to end, and the deadlines that bound them. */
class BridgeClientFailuresTest {

    private static final String OK = "{\"errors\":[],\"data\":[]}";
    private static final Duration SHORT = Duration.ofMillis(200);

    private ClientRig rig;

    @BeforeEach
    void start() throws Exception {
        rig = ClientRig.start();
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private BridgeClient client(Duration request) {
        return rig.client(ClientRig.timings(request));
    }

    private BridgeClient clientTrusting(BridgeTrust trust) {
        return rig.client(ClientRig.timings(Duration.ofSeconds(20)), rig.freeLimiter(), 0.5, trust);
    }

    @Test
    void aLeafFromAnotherCaIsUnreachableTlsAndNothingIsSent() throws Exception {
        TestPki.Issued stranger = TestPki.root("Stranger");
        BridgeTrust trust = new BridgeTrust(BridgeSettings.of("127.0.0.1", ClientRig.BRIDGE_ID, null), rig.clock,
            List.of(stranger.certificate()));

        assertThat(clientTrusting(trust).getAll(rig.farDeadline())).isEqualTo(new Unreachable<>(Reason.TLS));
        assertThat(rig.fake.requests()).isEmpty();
    }

    @Test
    void aLeafForAnotherBridgeIdIsUnreachableTls() throws Exception {
        BridgeTrust trust = new BridgeTrust(BridgeSettings.of("127.0.0.1", "ffffffffffffffff", null), rig.clock,
            List.of(rig.root.certificate()));

        assertThat(clientTrusting(trust).getAll(rig.farDeadline())).isEqualTo(new Unreachable<>(Reason.TLS));
    }

    @Test
    void aPinThatDoesNotMatchIsUnreachableTlsEvenWithTheRightCa() throws Exception {
        String otherPin = SpkiPin.hashOf(TestPki.selfSignedLeaf("other").certificate());

        assertThat(clientTrusting(rig.trust(otherPin)).getAll(rig.farDeadline()))
            .isEqualTo(new Unreachable<>(Reason.TLS));
    }

    @Test
    void aPinThatMatchesWorksEvenWhenTheCaIsNotTrusted() throws Exception {
        TestPki.Issued stranger = TestPki.root("Stranger");
        String pin = SpkiPin.hashOf(rig.leaf.certificate());
        BridgeTrust trust = new BridgeTrust(BridgeSettings.of("127.0.0.1", "ffffffffffffffff", pin), rig.clock,
            List.of(stranger.certificate()));
        rig.fake.enqueue(FakeBridge.json(200, OK));

        assertThat(clientTrusting(trust).getAll(rig.farDeadline())).isInstanceOf(Ok.class);
    }

    @Test
    void aRefusedConnectionIsUnreachableConnectRefused() throws Exception {
        BridgeClient client = client(Duration.ofSeconds(20));
        rig.fake.close();

        assertThat(client.getAll(rig.farDeadline())).isEqualTo(new Unreachable<>(Reason.CONNECT_REFUSED));
    }

    @Test
    void aConnectionClosedWithoutAWordIsRetriedOnceOnANewConnection() throws Exception {
        BridgeClient client = client(Duration.ofSeconds(20));
        rig.fake.enqueue(FakeBridge.closeWithoutAnswer(), FakeBridge.json(200, OK));

        BridgeResult<JsonNode> result = client.getAll(rig.farDeadline());

        assertThat(result).isInstanceOf(Ok.class);
        assertThat(rig.fake.requests()).hasSize(2);
    }

    @Test
    void aPutThatIsResetBeforeAnyAnswerIsSentOnceMoreAndNoMore() throws Exception {
        BridgeClient client = client(Duration.ofSeconds(20));
        JsonNode body = BridgeJson.mapper().readTree("{\"on\":{\"on\":true}}");
        rig.fake.enqueue(FakeBridge.closeWithoutAnswer(), FakeBridge.json(200, OK));

        BridgeResult<JsonNode> result = client.putGroupedLight(FakeIds.GROUPED_ROOM_1, body, rig.farDeadline());

        assertThat(result).isInstanceOf(Ok.class);
        assertThat(rig.fake.requests()).extracting(FakeBridge.Recorded::method).containsExactly("PUT", "PUT");
    }

    @Test
    void aResetRetryRebuildsATimeDependentBodyFromTheTimeOfTheRetry() throws Exception {
        BridgeClient client = rig.client(ClientRig.patientTimings(Duration.ofSeconds(20)));
        Instant endAt = rig.clock.instant().plusSeconds(1);
        rig.fake.enqueue(exchange -> {
            rig.clock.advance(Duration.ofMillis(400));
            exchange.close();
        }, FakeBridge.json(200, OK));

        BridgeResult<JsonNode> result = client.putLight("l1", sentAt -> durationTo(endAt, sentAt),
            rig.farDeadline());

        assertThat(result).isInstanceOf(Ok.class);
        assertThat(rig.fake.requests()).extracting(FakeBridge.Recorded::body).containsExactly(
            "{\"dynamics\":{\"duration\":1000}}", "{\"dynamics\":{\"duration\":600}}");
    }

    @Test
    void aResetRetryOfAFixedBodySendsTheSameBodyAgain() throws Exception {
        BridgeClient client = rig.client(ClientRig.patientTimings(Duration.ofSeconds(20)));
        JsonNode body = BridgeJson.mapper().readTree("{\"on\":{\"on\":true}}");
        rig.fake.enqueue(exchange -> {
            rig.clock.advance(Duration.ofMillis(400));
            exchange.close();
        }, FakeBridge.json(200, OK));

        assertThat(client.putLight("l1", body, rig.farDeadline())).isInstanceOf(Ok.class);

        assertThat(rig.fake.requests()).extracting(FakeBridge.Recorded::body).containsExactly(
            "{\"on\":{\"on\":true}}", "{\"on\":{\"on\":true}}");
    }

    private static JsonNode durationTo(Instant endAt, Instant sentAt) {
        return BridgeJson.mapper().createObjectNode().set("dynamics", BridgeJson.mapper().createObjectNode()
            .put("duration", Duration.between(sentAt, endAt).toMillis()));
    }

    @Test
    void aBodyCutOffAfterTheHeadersIsNotRetriedBecauseTheBridgeHasAlreadyAnswered() throws Exception {
        BridgeClient client = client(Duration.ofSeconds(20));
        JsonNode body = BridgeJson.mapper().readTree("{\"on\":{\"on\":true}}");
        rig.fake.enqueue(FakeBridge.cutOffMidBody(), FakeBridge.json(200, OK));

        BridgeResult<JsonNode> result = client.putGroupedLight(FakeIds.GROUPED_ROOM_1, body, rig.farDeadline());

        assertThat(result).isInstanceOf(BridgeErrors.class).isNotEqualTo(new Unreachable<>(Reason.RESET));
        assertThat(rig.fake.requests()).hasSize(1);
    }

    @Test
    void aSecondResetIsAFailureAndAPutIsSentExactlyTwice() throws Exception {
        BridgeClient client = client(Duration.ofSeconds(20));
        JsonNode body = BridgeJson.mapper().readTree("{\"on\":{\"on\":true}}");
        for (int resets = 0; resets < 10; resets++) {
            rig.fake.enqueue(FakeBridge.closeWithoutAnswer());
        }

        assertThat(client.putGroupedLight(FakeIds.GROUPED_ROOM_1, body, rig.farDeadline()))
            .isEqualTo(new Unreachable<>(Reason.RESET));
        assertThat(rig.fake.requests()).hasSize(2);
    }

    @Test
    void aBodyThatNeverFinishesFailsAtTheDeadlineAndTheNextCallUsesANewConnection() throws Exception {
        BridgeHttpClients shared = rig.httpClients(ClientRig.timings(SHORT));
        BridgeClient warm = rig.clientOn(shared, ClientRig.timings(Duration.ofSeconds(20)));
        BridgeClient client = rig.clientOn(shared, ClientRig.timings(SHORT));
        rig.fake.enqueue(FakeBridge.json(200, OK));
        assertThat(warm.getAll(rig.farDeadline())).isInstanceOf(Ok.class);
        CountDownLatch clientGone = new CountDownLatch(1);
        rig.fake.enqueue(FakeBridge.stall(clientGone));

        BridgeResult<JsonNode> result = client.getAll(rig.farDeadline());

        assertThat(result).isEqualTo(new TimedOut<>(Stage.REQUEST, true));
        assertThat(clientGone.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS))
            .as("the fake saw its socket closed").isTrue();
        rig.fake.enqueue(FakeBridge.json(200, OK));
        assertThat(client.getAll(rig.farDeadline())).isInstanceOf(Ok.class);
        assertThat(rig.fake.connections()).isEqualTo(2);
    }

    @Test
    void aCommandDeadlineThatComesBeforeTheCallsOwnIsATimeoutThatSaysSo() throws Exception {
        BridgeClient client = client(Duration.ofSeconds(20));
        CountDownLatch clientGone = new CountDownLatch(1);
        rig.fake.enqueue(FakeBridge.stall(clientGone));

        BridgeResult<JsonNode> result = client.getAll(rig.clock.instant().plus(SHORT));

        assertThat(result).isEqualTo(new TimedOut<>(Stage.REQUEST, false));
    }

    @Test
    void aCommandDeadlineExactlyAtTheCallsOwnCountsAsTheCallsOwn() throws Exception {
        BridgeClient client = client(SHORT);
        rig.fake.enqueue(FakeBridge.stall(new CountDownLatch(1)));

        BridgeResult<JsonNode> result = client.getAll(rig.clock.instant().plus(SHORT));

        assertThat(result).isEqualTo(new TimedOut<>(Stage.REQUEST, true));
    }

    @Test
    void aDeadlineThatHasAlreadyPassedFailsAtTheLimiterAndNothingIsSent() throws Exception {
        BridgeClient client = client(Duration.ofSeconds(20));

        BridgeResult<JsonNode> result = client.getAll(rig.clock.instant());

        assertThat(result).isEqualTo(new TimedOut<>(Stage.LIMITER, false));
        assertThat(rig.fake.requests()).isEmpty();
    }

    @Test
    void aCallThatWaitsAtTheLimiterPastItsDeadlineFailsAtTheLimiterAndSendsNothingMore() throws Exception {
        BridgeLimiter limiter = new BridgeLimiter(rig.clock, rig.waiter, Duration.ofSeconds(1), Duration.ofMillis(100));
        BridgeClient client = rig.client(ClientRig.timings(Duration.ofSeconds(20)), limiter);
        rig.fake.enqueue(FakeBridge.json(200, OK));
        assertThat(client.getAll(rig.farDeadline())).isInstanceOf(Ok.class);

        Future<BridgeResult<JsonNode>> second = rig.async(() -> client.getAll(rig.clock.instant().plusMillis(500)));
        rig.waiter.awaitEntries(1);
        rig.clock.advance(Duration.ofMillis(500));

        assertThat(second.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS))
            .isEqualTo(new TimedOut<>(Stage.LIMITER, false));
        assertThat(rig.fake.requests()).hasSize(1);
    }

    @Test
    void aLightCallGoesThroughTheLimiterAsALightCall() throws Exception {
        BridgeLimiter limiter = new BridgeLimiter(rig.clock, rig.waiter, Duration.ofSeconds(1), Duration.ofMillis(100));
        BridgeClient client = rig.client(ClientRig.timings(Duration.ofSeconds(20)), limiter);
        rig.fake.enqueue(FakeBridge.json(200, OK), FakeBridge.json(200, OK));
        Instant start = rig.clock.instant();
        JsonNode body = BridgeJson.mapper().readTree("{}");
        assertThat(client.putLight("l1", body, rig.farDeadline())).isInstanceOf(Ok.class);

        Future<BridgeResult<JsonNode>> second = rig.async(() -> client.putLight("l1", body, rig.farDeadline()));
        rig.waiter.awaitEntries(1);

        assertThat(rig.waiter.untils()).containsExactly(start.plusMillis(100));
        rig.clock.advance(Duration.ofMillis(100));
        assertThat(second.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isInstanceOf(Ok.class);
    }

    @Test
    void anInterruptedCallStopsWaitingForTheBridgeAndClosesTheExchange() throws Exception {
        BridgeClient client = client(Duration.ofSeconds(20));
        rig.fake.enqueue(FakeBridge.json(200, OK));
        assertThat(client.getAll(rig.farDeadline())).as("warms the connection").isInstanceOf(Ok.class);
        CountDownLatch clientGone = new CountDownLatch(1);
        rig.fake.enqueue(FakeBridge.stall(clientGone));
        int before = rig.fake.requests().size();
        CompletableFuture<BridgeResult<JsonNode>> outcome = new CompletableFuture<>();
        Thread caller = Thread.ofVirtual().start(() -> {
            try {
                outcome.complete(client.getAll(rig.farDeadline()));
            } catch (InterruptedException e) {
                outcome.completeExceptionally(e);
            }
        });
        rig.fake.awaitRequests(before + 1);

        caller.interrupt();

        try {
            outcome.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
            throw new AssertionError("The interrupted call returned a result");
        } catch (ExecutionException e) {
            assertThat(e.getCause()).isInstanceOf(InterruptedException.class);
        }
        assertThat(clientGone.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();
    }
}
