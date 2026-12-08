package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * How the monitor's status follows the bridge: the probe, a command's hard failure, timeouts that count and ones
 * that do not, a bridge of the wrong identity, the SSE formats on a live stream, and the liveness check.
 */
class BridgeStatusFlowTest {

    private static final Duration SECOND = Duration.ofSeconds(1);
    private static final String BRIDGE_EVENT_BODY = "[{\"type\":\"update\",\"data\":[";

    private final CountDownLatch release = new CountDownLatch(1);
    private MonitorRig m;

    @AfterEach
    void stop() {
        release.countDown();
        if (m != null) {
            m.close();
        }
    }

    private static String lightEvent(double brightness, String lineEnd) {
        return "data: " + BRIDGE_EVENT_BODY + lineEnd + "data: {\"id\":\"" + FakeIds.LIGHT_1
            + "\",\"type\":\"light\",\"dimming\":{\"brightness\":" + brightness + "}}]}]" + lineEnd;
    }

    private BridgeResult<JsonNode> cutShortCall() throws Exception {
        m.rig.fake.enqueueAt(MonitorRig.BRIDGE, FakeBridge.holdUntil(release, FakeBridge.json(200, MonitorRig.OK)));
        return m.client.getType("bridge", m.rig.clock.instant().plusMillis(50));
    }

    /**
     * A reconciliation that finds a difference forces the stream to reconnect. This parks that reconnection's
     * stream open until the test ends, so the cache stays as the reconciliation left it and nothing else is
     * reported meanwhile.
     */
    private void holdTheReconnect() {
        m.rig.fake.enqueueAt(FakeStream.PATH, FakeBridge.holdUntil(release, FakeBridge.json(503, "")));
    }

    // ---- the probe ----

    @Test
    void oneProbeFailureDoesNotTakeTheBridgeOffline() throws Exception {
        m = MonitorRig.createWithShortProbe(1_000, ClientRig.timings(Duration.ofMillis(400)));
        m.warm();
        m.startOnline(MonitorRig.snapshot());
        m.rig.fake.enqueueAt(MonitorRig.BRIDGE, FakeBridge.holdUntil(release, FakeBridge.json(200, MonitorRig.OK)));

        Ticks.advanceAndAwait(m, Duration.ofSeconds(30));

        assertThat(m.rig.fake.requestsTo(MonitorRig.BRIDGE)).hasSize(1);
        assertThat(m.listener.log()).containsExactly("cache", "online:true");
    }

    @Test
    void twoConsecutiveProbeFailuresTakeTheBridgeOfflineAndForceAReconnectWithNoBackoff() throws Exception {
        m = MonitorRig.createWithShortProbe(1_000, ClientRig.timings(Duration.ofMillis(400)));
        m.warm();
        FakeStream second = new FakeStream();
        m.startOnline(MonitorRig.snapshot(), second);
        int streamsBefore = m.rig.fake.requestsTo(FakeStream.PATH).size();
        m.rig.fake.enqueueAt(MonitorRig.BRIDGE, FakeBridge.holdUntil(release, FakeBridge.json(200, MonitorRig.OK)),
            FakeBridge.holdUntil(release, FakeBridge.json(200, MonitorRig.OK)));

        Ticks.advanceAndAwait(m, Duration.ofSeconds(30));
        assertThat(m.listener.log()).as("one timeout is not enough").doesNotContain("online:false");
        Ticks.advanceAndAwait(m, Duration.ofSeconds(30));

        second.awaitConnected();
        m.listener.awaitCount("online:true", 2);
        assertThat(m.listener.log()).containsExactly("cache", "online:true", "online:false", "cache", "online:true");
        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).hasSize(streamsBefore + 1);
    }

    @Test
    void aProbeThatAnswersKeepsTheBridgeOnline() throws Exception {
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());
        m.rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(200, MonitorRig.OK));

        for (int tick = 0; tick < 3; tick++) {
            Ticks.advanceAndAwait(m, Duration.ofSeconds(30));
        }

        assertThat(m.rig.fake.requestsTo(MonitorRig.BRIDGE)).hasSize(3);
        assertThat(m.listener.log()).containsExactly("cache", "online:true");
    }

    // ---- commands ----

    @Test
    void oneHardFailureFromACommandTakesTheBridgeOfflineAndForcesAReconnectAndTheCatchUpBringsItBack()
            throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream second = new FakeStream();
        FakeStream first = m.startOnline(MonitorRig.snapshot(), second);

        m.health.record(new Unreachable<>(Reason.CONNECT_REFUSED));
        first.awaitClientGone();
        second.awaitConnected();
        m.listener.awaitCount("online:true", 2);

        assertThat(m.listener.log()).containsExactly("cache", "online:true", "online:false", "cache", "online:true");
        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).hasSize(2);
    }

    @Test
    void aLimiterDeadlineFailureAndACallCutShortByItsCommandDeadlineDoNotCountTowardsTwoTimeouts()
            throws Exception {
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());

        BridgeResult<JsonNode> cutShort = cutShortCall();
        BridgeLimiter limiter = new BridgeLimiter(m.rig.clock, m.rig.waiter, SECOND, Duration.ofMillis(100));
        BridgeClient starved = m.rig.client(ClientRig.timings(Duration.ofSeconds(20)), limiter);
        assertThat(limiter.acquire(CallClass.GROUP, m.rig.farDeadline())).isTrue();
        Future<BridgeResult<JsonNode>> queued = m.rig.async(
            () -> starved.getAll(m.rig.clock.instant().plusMillis(500)));
        m.rig.waiter.awaitEntries(1);
        m.rig.clock.advance(Duration.ofMillis(500));
        BridgeResult<JsonNode> limited = queued.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        assertThat(cutShort).isEqualTo(new TimedOut<JsonNode>(Stage.REQUEST, false));
        assertThat(limited).isEqualTo(new TimedOut<JsonNode>(Stage.LIMITER, false));
        m.health.record(cutShort);
        m.health.record(limited);
        m.health.record(cutShort);
        m.health.record(limited);
        assertThat(m.listener.log()).containsExactly("cache", "online:true");
    }

    // ---- the bridge's identity ----

    @Test
    void aBridgeIdMismatchReportsTlsFailedAndKeepsTheOldCache() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream second = new FakeStream();
        m.startOnline(MonitorRig.snapshot(), second);
        CacheView before = m.cache.current();
        m.rig.fake.serveAlways(MonitorRig.RESOURCE,
            FakeBridge.json(200, MonitorRig.snapshotOfBridge("1111111111111111")));
        Instant now = m.rig.clock.instant();

        m.health.record(new Unreachable<>(Reason.CONNECT_REFUSED));
        m.listener.awaitCount("tls:true", 1);
        m.loopWaiter.awaitUntilRecorded(now.plus(SECOND));

        assertThat(m.cache.current()).isSameAs(before);
        assertThat(m.listener.log()).containsExactly("cache", "online:true", "online:false", "tls:true");
    }

    @Test
    void aGoodFullReadAfterAMismatchClearsTlsFailedAndBringsTheBridgeBackOnline() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream second = new FakeStream();
        FakeStream third = new FakeStream();
        m.startOnline(MonitorRig.snapshot(), second, third);
        m.rig.fake.enqueueAt(MonitorRig.RESOURCE,
            FakeBridge.json(200, MonitorRig.snapshotOfBridge("1111111111111111")));
        Instant now = m.rig.clock.instant();
        m.health.record(new Unreachable<>(Reason.CONNECT_REFUSED));
        m.listener.awaitCount("tls:true", 1);
        m.loopWaiter.awaitUntilRecorded(now.plus(SECOND));

        m.rig.clock.advance(SECOND);
        m.listener.awaitCount("online:true", 2);

        assertThat(m.listener.log()).containsExactly("cache", "online:true", "online:false", "tls:true", "cache",
            "tls:false", "online:true");
    }

    // ---- SSE on a live stream ----

    @Test
    void multiLineDataCommentsAndBothLineEndsParseOnALiveStream() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream stream = m.startOnline(MonitorRig.snapshot());

        stream.push(": a comment\nid: 9:0\n" + lightEvent(11.0, "\n") + "\n");
        m.listener.awaitCount("cache", 2);
        assertThat(m.brightness(FakeIds.LIGHT_1)).as("LF line ends").isEqualTo(11.0);

        stream.push(": another\r\nid: 9:1\r\n" + lightEvent(12.0, "\r\n") + "\r\n");
        m.listener.awaitCount("cache", 3);
        assertThat(m.brightness(FakeIds.LIGHT_1)).as("CRLF line ends").isEqualTo(12.0);
    }

    @Test
    void anEventSplitOverTwoWritesIsAppliedOnceWhole() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream stream = m.startOnline(MonitorRig.snapshot());
        String whole = lightEvent(13.0, "\n") + "\n";

        stream.push(whole.substring(0, 30));
        stream.push(whole.substring(30));
        m.listener.awaitCount("cache", 2);

        assertThat(m.brightness(FakeIds.LIGHT_1)).isEqualTo(13.0);
    }

    @Test
    void aMalformedPayloadIsSkippedAndTheNextEventStillApplies() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream stream = m.startOnline(MonitorRig.snapshot());

        stream.push("data: {this is not json\n\n");
        stream.pushEvent(MonitorRig.brightnessEvent(FakeIds.LIGHT_1, 14.0));
        m.listener.awaitCount("cache", 2);

        assertThat(m.brightness(FakeIds.LIGHT_1)).isEqualTo(14.0);
        assertThat(m.listener.log()).containsExactly("cache", "online:true", "cache");
        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).as("the loop did not end").hasSize(1);
    }

    @Test
    void anErrorEventChangesNothingAndTheStreamGoesOn() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream stream = m.startOnline(MonitorRig.snapshot());

        stream.pushEvent("[{\"type\":\"error\",\"data\":[{\"description\":\"x\"}]}]");
        stream.pushEvent(MonitorRig.brightnessEvent(FakeIds.LIGHT_1, 15.0));
        m.listener.awaitCount("cache", 2);

        assertThat(m.brightness(FakeIds.LIGHT_1)).isEqualTo(15.0);
    }

    // ---- reconciliation ----

    @Test
    void reconciliationFixesAValueTheStreamNeverDeliveredAndLogsTheTypeAndCountOnly() throws Exception {
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());
        holdTheReconnect();
        m.rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(200, MonitorRig.OK));
        m.rig.fake.serveAlways(MonitorRig.GROUPED_LIGHT,
            FakeBridge.json(200, MonitorRig.groupedLights(FakeIds.GROUPED_ROOM_1, 10.0)));
        m.rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.read("scene")));
        try (LogCapture log = LogCapture.of(Reconciler.class)) {
            Ticks.advanceAndAwait(m, Duration.ofMinutes(5));
            m.rig.fake.awaitRequestsTo(FakeStream.PATH, 2);

            assertThat(log.everything()).hasSize(1).first().asString().contains("1 difference(s) in grouped_light")
                .doesNotContain("Room").doesNotContain("000000");
        }

        assertThat(m.cache.current().groupedLight(FakeIds.ROOM_1).orElseThrow().dimming().brightness())
            .isEqualTo(10.0);
        assertThat(m.listener.log()).containsExactly("cache", "online:true", "cache");
        assertThat(m.scheduler.failures()).isEmpty();
    }

    @Test
    void reconciliationOfSceneChangesIsLoggedToo() throws Exception {
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());
        holdTheReconnect();
        m.rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(200, MonitorRig.OK));
        m.rig.fake.serveAlways(MonitorRig.GROUPED_LIGHT, FakeBridge.json(200, MonitorRig.read("grouped_light")));
        m.rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.OK));
        try (LogCapture log = LogCapture.of(Reconciler.class)) {
            Ticks.advanceAndAwait(m, Duration.ofMinutes(5));
            m.rig.fake.awaitRequestsTo(FakeStream.PATH, 2);

            assertThat(log.everything()).hasSize(1).first().asString().contains("19 difference(s) in scene");
        }

        assertThat(m.cache.current().scenes()).isEmpty();
    }

    @Test
    void reconciliationThatFindsNothingLogsNothingAndTellsNoOne() throws Exception {
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());
        m.rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(200, MonitorRig.OK));
        m.rig.fake.serveAlways(MonitorRig.GROUPED_LIGHT, FakeBridge.json(200, MonitorRig.read("grouped_light")));
        m.rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.read("scene")));
        try (LogCapture log = LogCapture.of(Reconciler.class)) {
            Ticks.advanceAndAwait(m, Duration.ofMinutes(5));

            assertThat(log.everything()).isEmpty();
        }

        assertThat(m.rig.fake.requestsTo(MonitorRig.GROUPED_LIGHT)).hasSize(1);
        assertThat(m.rig.fake.requestsTo(MonitorRig.SCENE)).hasSize(1);
        assertThat(m.listener.log()).containsExactly("cache", "online:true");
    }

    // ---- liveness and shutdown ----

    @Test
    void theLivenessCheckFailsWhenTheLoopStopsMakingProgress() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream stream = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, stream.reply());
        m.rig.fake.enqueueAt(MonitorRig.RESOURCE, FakeBridge.holdUntil(release,
            FakeBridge.json(200, MonitorRig.snapshot())));
        m.monitor.start();
        m.rig.fake.awaitRequestsTo(MonitorRig.RESOURCE, 1);
        assertThat(m.liveness.evaluate().healthy()).isTrue();

        m.rig.clock.advance(Duration.ofSeconds(60));
        assertThat(m.liveness.evaluate().healthy()).as("60 s is within the limit").isTrue();
        m.rig.clock.advance(SECOND);
        Liveness check = m.liveness.evaluate().checks().get(EventStreamLoop.LIVENESS_NAME);

        assertThat(check.healthy()).isFalse();
        assertThat(check.reason()).contains("61 s");
    }

    @Test
    void theLivenessCheckStaysHealthyWhileTheLoopWaitsForDataAndForARetry() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream first = m.startOnline(MonitorRig.snapshot());

        m.rig.clock.advance(Duration.ofSeconds(50));
        m.loopWaiter.awaitUntilRecorded(m.rig.clock.instant().plus(MonitorRig.SLICE));
        m.rig.clock.advance(Duration.ofSeconds(50));
        m.loopWaiter.awaitUntilRecorded(m.rig.clock.instant().plus(MonitorRig.SLICE));

        assertThat(m.liveness.evaluate().healthy()).as("100 s idle in all, but progress every slice").isTrue();
        first.drop();
    }

    @Test
    void aStoppedLoopIsNeverUnhealthy() throws Exception {
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());

        m.monitor.close();
        m.rig.clock.advance(Duration.ofMinutes(10));

        assertThat(m.liveness.evaluate().healthy()).isTrue();
    }

    @Test
    void theLoopStopsWithinTheJoinBoundWhileFollowingTheStreamAndClosesIt() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream stream = m.startOnline(MonitorRig.snapshot());

        m.monitor.close();

        assertThat(m.monitor.loop().isAlive()).isFalse();
        stream.awaitClientGone();
        assertThat(m.scheduler.pendingTasks()).isZero();
    }

    @Test
    void theLoopStopsWithinTheJoinBoundWhileTheGetIsHeld() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream stream = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, stream.reply());
        m.rig.fake.enqueueAt(MonitorRig.RESOURCE, FakeBridge.holdUntil(release,
            FakeBridge.json(200, MonitorRig.snapshot())));
        m.monitor.start();
        m.rig.fake.awaitRequestsTo(MonitorRig.RESOURCE, 1);

        m.monitor.close();

        assertThat(m.monitor.loop().isAlive()).isFalse();
        stream.awaitClientGone();
    }

    @Test
    void theLoopStopsWithinTheJoinBoundWhileWaitingOutABackoff() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream stream = m.startOnline(MonitorRig.snapshot());
        stream.drop();
        m.loopWaiter.awaitUntilRecorded(m.rig.clock.instant().plus(SECOND));

        m.monitor.close();

        assertThat(m.monitor.loop().isAlive()).isFalse();
        assertThat(m.scheduler.pendingTasks()).as("the stale-stream timer is cancelled too").isZero();
    }

    @Test
    void closingAMonitorThatNeverStartedIsHarmless() throws Exception {
        m = MonitorRig.create(1_000);

        m.monitor.close();

        assertThat(m.monitor.loop().isAlive()).isFalse();
    }

    @Test
    void aLoopCannotBeStartedTwice() throws Exception {
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());

        org.assertj.core.api.Assertions.assertThatThrownBy(m.monitor::start)
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void startingSchedulesTheProbeAndReconciliationAndClosingCancelsThem() throws Exception {
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());
        assertThat(m.scheduler.pendingTasks()).isEqualTo(2);

        m.monitor.close();

        assertThat(m.scheduler.pendingTasks()).isZero();
    }
}
