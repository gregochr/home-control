package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The probe and reconciliation on their own, without the loop: what they feed, skip, drop and preserve. */
class BackgroundReadsTest {

    private static final Duration LONG = TestPatience.SOCKET;

    private final CountDownLatch release = new CountDownLatch(1);
    private final RecordingListener listener = new RecordingListener();
    private final BridgeHealth health = new BridgeHealth(listener);
    private final BridgeCache cache = new BridgeCache(ClientRig.BRIDGE_ID);
    private final AtomicInteger reconnects = new AtomicInteger();
    private ClientRig rig;
    private BridgeClient client;

    @BeforeEach
    void start() throws Exception {
        rig = ClientRig.start();
        client = rig.client(ClientRig.timings(LONG));
        health.onForcedReconnect(reconnects::incrementAndGet);
    }

    @AfterEach
    void stop() {
        release.countDown();
        rig.close();
    }

    private FakeBridge.Reply held(String body) {
        return FakeBridge.holdUntil(release, FakeBridge.json(200, body));
    }

    /** Runs a task on a platform thread, so the test can interrupt it and read its interrupt status afterwards. */
    private Thread runOnAThread(Runnable task, AtomicBoolean interruptedAtEnd) {
        Thread thread = new Thread(() -> {
            task.run();
            interruptedAtEnd.set(Thread.currentThread().isInterrupted());
        });
        thread.start();
        return thread;
    }

    // ---- the probe ----

    @Test
    void theProbeAsksTheBridgeResourceAndFeedsItsResultToTheRules() throws Exception {
        BridgeKit.caughtUp(health);
        for (int resets = 0; resets < 20; resets++) {
            rig.fake.enqueueAt(MonitorRig.BRIDGE, FakeBridge.closeWithoutAnswer());
        }
        BridgeProbe probe = new BridgeProbe(client, health);

        probe.run();
        assertThat(listener.log()).as("one reset is not a hard failure").containsExactly("online:true");
        probe.run();

        assertThat(listener.log()).as("a second reset is").containsExactly("online:true", "online:false");
        assertThat(reconnects).hasValue(1);
        assertThat(rig.fake.requestsTo(MonitorRig.BRIDGE).get(0).method()).isEqualTo("GET");
    }

    @Test
    void aProbeThatMeetsTheBridgeBootingWhileTheStreamIsBelievedLiveForcesAReconnectOnce() {
        BridgeKit.caughtUp(health);
        rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(503, ""));
        BridgeProbe probe = new BridgeProbe(client, health);

        probe.run();
        probe.run();

        assertThat(listener.log()).containsExactly("online:true", "online:false");
        assertThat(reconnects).as("the second 503 finds the bridge already offline").hasValue(1);
    }

    @Test
    void aProbeWhose503ArrivesAfterAReplacementStreamHasCaughtUpLeavesTheBridgeOnline() throws Exception {
        BridgeKit.caughtUp(health);
        BridgeProbe probe = new BridgeProbe(client, health);
        rig.fake.enqueueAt(MonitorRig.BRIDGE, FakeBridge.holdUntil(release, FakeBridge.json(503, "")));
        Future<?> running = rig.async(() -> {
            probe.run();
            return null;
        });
        rig.fake.awaitRequestsTo(MonitorRig.BRIDGE, 1);

        BridgeKit.caughtUp(health);
        release.countDown();
        running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        assertThat(listener.log()).as("no offline report for the recovered bridge")
            .containsExactly("online:true");
        assertThat(reconnects).hasValue(0);
    }

    @Test
    void aReconciliationRead503ThatArrivesAfterACatchUpLeavesTheBridgeOnline() throws Exception {
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        BridgeKit.caughtUp(health);
        rig.fake.enqueueAt(MonitorRig.GROUPED_LIGHT, FakeBridge.holdUntil(release, FakeBridge.json(503, "")));
        rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.read("scene")));
        Future<?> running = rig.async(() -> {
            reconciler().run();
            return null;
        });
        rig.fake.awaitRequestsTo(MonitorRig.GROUPED_LIGHT, 1);

        BridgeKit.caughtUp(health);
        release.countDown();
        running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        assertThat(reconnects).hasValue(0);
        assertThat(listener.log()).doesNotContain("online:false");
    }

    @Test
    void aProbeThatMeetsTheBridgeBootingBeforeAnyCatchUpForcesNothing() {
        rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(503, ""));

        new BridgeProbe(client, health).run();

        assertThat(listener.log()).isEmpty();
        assertThat(reconnects).hasValue(0);
    }

    @Test
    void aProbeThatIsRefusedTellsTheListenerTheKeyWasRefused() {
        rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(403, "{\"errors\":[],\"data\":[]}"));
        BridgeProbe probe = new BridgeProbe(client, health);

        probe.run();
        probe.run();

        assertThat(listener.log()).containsExactly("key:true");
    }

    @Test
    void aProbeThatBeginsWhileTheLastIsStillGoingIsSkipped() throws Exception {
        BridgeProbe probe = new BridgeProbe(client, health);
        rig.fake.enqueueAt(MonitorRig.BRIDGE, held(MonitorRig.OK));
        Future<?> first = rig.async(() -> {
            probe.run();
            return null;
        });
        rig.fake.awaitRequestsTo(MonitorRig.BRIDGE, 1);

        probe.run();
        assertThat(rig.fake.requestsTo(MonitorRig.BRIDGE)).as("the second run did nothing").hasSize(1);
        release.countDown();
        first.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        rig.fake.enqueueAt(MonitorRig.BRIDGE, FakeBridge.json(200, MonitorRig.OK));
        probe.run();
        assertThat(rig.fake.requestsTo(MonitorRig.BRIDGE)).as("a probe can run again once the last is over")
            .hasSize(2);
    }

    @Test
    void aProbeThatIsInterruptedKeepsTheInterruptAndLetsTheNextOneRun() throws Exception {
        BridgeProbe probe = new BridgeProbe(client, health);
        rig.fake.enqueueAt(MonitorRig.BRIDGE, held(MonitorRig.OK));
        AtomicBoolean interrupted = new AtomicBoolean();
        Thread thread = runOnAThread(probe, interrupted);
        rig.fake.awaitRequestsTo(MonitorRig.BRIDGE, 1);

        thread.interrupt();
        thread.join(LONG);

        assertThat(thread.isAlive()).isFalse();
        assertThat(interrupted).isTrue();
        rig.fake.enqueueAt(MonitorRig.BRIDGE, FakeBridge.json(200, MonitorRig.OK));
        probe.run();
        assertThat(rig.fake.requestsTo(MonitorRig.BRIDGE)).hasSize(2);
    }

    // ---- reconciliation ----

    private Reconciler reconciler() {
        return new Reconciler(client, cache, health);
    }

    private void serveReads() {
        rig.fake.serveAlways(MonitorRig.GROUPED_LIGHT, FakeBridge.json(200, MonitorRig.read("grouped_light")));
        rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.read("scene")));
    }

    @Test
    void reconciliationDoesNothingBeforeTheFirstFullRead() {
        serveReads();

        reconciler().run();

        assertThat(rig.fake.requests()).isEmpty();
    }

    @Test
    void reconciliationReadsGroupedLightsThenScenes() {
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        serveReads();

        reconciler().run();

        assertThat(rig.fake.requests()).extracting(FakeBridge.Recorded::path)
            .containsExactly(MonitorRig.GROUPED_LIGHT, MonitorRig.SCENE);
    }

    private void serveGroupedLights(double... brightness) {
        rig.fake.enqueueAt(MonitorRig.GROUPED_LIGHT, java.util.Arrays.stream(brightness)
            .mapToObj(value -> FakeBridge.json(200, MonitorRig.groupedLights(FakeIds.GROUPED_ROOM_1, value)))
            .toArray(FakeBridge.Reply[]::new));
        rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.read("scene")));
    }

    @Test
    void aSingleDifferenceIsMergedAndToldButDoesNotForceAReconnect() {
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        serveGroupedLights(10.0);

        reconciler().run();

        assertThat(listener.log()).containsExactly("cache");
        assertThat(cache.current().groupedLight(FakeIds.ROOM_1).orElseThrow().dimming().brightness()).isEqualTo(10.0);
        assertThat(reconnects).as("an event may simply have been in flight when the read was made").hasValue(0);
    }

    @Test
    void anEventThatLandsJustAfterTheReadLeavesTheNextRunWithNothingToFindAndNoReconnect() throws Exception {
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        serveGroupedLights(10.0, 10.0);
        Reconciler reconciler = reconciler();
        reconciler.run();

        cache.apply(java.util.List.of(new CacheEvent(CacheEvent.Kind.UPDATE, BridgeJson.mapper().readTree(
            "{\"id\":\"" + FakeIds.GROUPED_ROOM_1 + "\",\"type\":\"grouped_light\","
                + "\"dimming\":{\"brightness\":10.0}}"))));
        reconciler.run();

        assertThat(reconnects).hasValue(0);
    }

    @Test
    void aDifferenceThatPersistsOnTheNextRunForcesTheStreamToReconnectOnce() {
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        serveGroupedLights(10.0, 20.0, 30.0);
        Reconciler reconciler = reconciler();

        reconciler.run();
        reconciler.run();

        assertThat(listener.log()).containsExactly("cache", "cache");
        assertThat(reconnects).as("the stream missed an event on two runs in a row, so it starts over").hasValue(1);

        reconciler.run();

        assertThat(reconnects).as("a forced reconnect starts the count again").hasValue(1);
    }

    @Test
    void aRunWithNoDifferenceBetweenTwoDifferingRunsStartsTheCountAgain() {
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        serveGroupedLights(10.0, 10.0, 30.0);
        Reconciler reconciler = reconciler();

        reconciler.run();
        reconciler.run();
        reconciler.run();

        assertThat(reconnects).hasValue(0);
    }

    @Test
    void aDifferenceInAnotherTypeDoesNotCountTowardsPersistence() {
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        rig.fake.enqueueAt(MonitorRig.GROUPED_LIGHT,
            FakeBridge.json(200, MonitorRig.groupedLights(FakeIds.GROUPED_ROOM_1, 10.0)),
            FakeBridge.json(200, MonitorRig.groupedLights(FakeIds.GROUPED_ROOM_1, 10.0)));
        rig.fake.enqueueAt(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.read("scene")),
            FakeBridge.json(200, MonitorRig.OK));
        Reconciler reconciler = reconciler();

        reconciler.run();
        reconciler.run();

        assertThat(listener.log()).containsExactly("cache", "cache");
        assertThat(reconnects).as("grouped lights differed once, scenes once").hasValue(0);
    }

    @Test
    void aReconciliationThatFindsNothingForcesNothing() {
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        serveReads();

        reconciler().run();

        assertThat(listener.log()).isEmpty();
        assertThat(reconnects).hasValue(0);
    }

    @Test
    void aReconciliationThatCouldNotReadAnythingForcesNothing() {
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        rig.fake.serveAlways(MonitorRig.GROUPED_LIGHT, FakeBridge.json(500, ""));
        rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(500, ""));

        reconciler().run();

        assertThat(listener.log()).isEmpty();
        assertThat(reconnects).hasValue(0);
    }

    @Test
    void aReadOvertakenByABatchIsDroppedAndNothingIsReported() throws Exception {
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        rig.fake.enqueueAt(MonitorRig.GROUPED_LIGHT,
            held(MonitorRig.groupedLights(FakeIds.GROUPED_ROOM_1, 10.0)));
        rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.read("scene")));
        Future<?> running = rig.async(() -> {
            reconciler().run();
            return null;
        });
        rig.fake.awaitRequestsTo(MonitorRig.GROUPED_LIGHT, 1);
        cache.apply(java.util.List.of(new CacheEvent(CacheEvent.Kind.UPDATE, BridgeJson.mapper().readTree(
            "{\"id\":\"" + FakeIds.LIGHT_1 + "\",\"type\":\"light\",\"dimming\":{\"brightness\":5.0}}"))));

        try (LogCapture log = LogCapture.of(Reconciler.class)) {
            release.countDown();
            running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

            assertThat(log.everything()).hasSize(1).first().asString().contains("dropped");
        }

        assertThat(cache.current().groupedLight(FakeIds.ROOM_1).orElseThrow().dimming().brightness())
            .isEqualTo(60.0);
        assertThat(listener.log()).isEmpty();
        assertThat(reconnects).as("a dropped read says nothing about the stream").hasValue(0);
    }

    @Test
    void aReadThatFailedIsNotMergedAndTheOtherTypeStillIs() {
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        rig.fake.serveAlways(MonitorRig.GROUPED_LIGHT, FakeBridge.json(500, ""));
        rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.OK));

        reconciler().run();

        assertThat(cache.current().groupedLight(FakeIds.ROOM_1)).isPresent();
        assertThat(cache.current().scenes()).isEmpty();
        assertThat(listener.log()).containsExactly("cache");
        assertThat(reconnects).as("the scenes differed once, which is not yet persistent").hasValue(0);
    }

    @Test
    void aReconciliationThatBeginsWhileTheLastIsStillGoingIsSkipped() throws Exception {
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        rig.fake.enqueueAt(MonitorRig.GROUPED_LIGHT, held(MonitorRig.read("grouped_light")));
        rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.read("scene")));
        Reconciler reconciler = reconciler();
        Future<?> first = rig.async(() -> {
            reconciler.run();
            return null;
        });
        rig.fake.awaitRequestsTo(MonitorRig.GROUPED_LIGHT, 1);

        reconciler.run();
        assertThat(rig.fake.requests()).as("the second run did nothing").hasSize(1);
        release.countDown();
        first.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void aReconciliationThatIsInterruptedKeepsTheInterruptAndCanRunAgain() throws Exception {
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        rig.fake.enqueueAt(MonitorRig.GROUPED_LIGHT, held(MonitorRig.read("grouped_light")));
        Reconciler reconciler = reconciler();
        AtomicBoolean interrupted = new AtomicBoolean();
        Thread thread = runOnAThread(reconciler, interrupted);
        rig.fake.awaitRequestsTo(MonitorRig.GROUPED_LIGHT, 1);

        thread.interrupt();
        thread.join(LONG);

        assertThat(thread.isAlive()).isFalse();
        assertThat(interrupted).isTrue();
        serveReads();
        reconciler.run();
        assertThat(rig.fake.requestsTo(MonitorRig.SCENE)).hasSize(1);
    }
}
