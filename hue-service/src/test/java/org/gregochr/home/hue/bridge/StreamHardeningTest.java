package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The monitor as a whole, against a fake bridge: a stream that died with a rebooting bridge or that missed events is
 * reconnected, and a refused app key is told and logged once per change, whichever call meets it.
 */
class StreamHardeningTest {

    private static final String REFUSED = "{\"errors\":[{\"description\":\"unauthorized user\"}],\"data\":[]}";
    private static final Duration BACKOFF_PAST = Duration.ofSeconds(60);

    private MonitorRig m;

    @AfterEach
    void stop() {
        if (m != null) {
            m.close();
        }
    }

    /**
     * Settings whose probe never falls due inside a test's clock steps: these tests are about reconciliation, and a
     * probe running on its own thread at the same tick as a forced reconnect can meet a connection the reconnect is
     * tearing down, take the bridge offline, and change the listener's log by the luck of the schedule.
     */
    private static MonitorSettings reconciliationOnly() {
        return new MonitorSettings(MonitorRig.stream(1_000), Duration.ofDays(1), Duration.ofMinutes(5));
    }

    // ---- a dead stream goes unnoticed (H1) ----

    @Test
    void aProbeThatMeetsThe503OfARebootedBridgeForcesTheStreamToReconnectAtOnce() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream second = new FakeStream();
        FakeStream first = m.startOnline(MonitorRig.snapshot(), second);
        m.rig.fake.enqueueAt(MonitorRig.BRIDGE, FakeBridge.json(503, ""));

        Ticks.advanceAndAwait(m, Duration.ofSeconds(30));

        first.awaitClientGone();
        second.awaitConnected();
        m.listener.awaitCount("online:true", 2);
        assertThat(m.listener.log()).containsExactly("cache", "online:true", "online:false", "cache", "online:true");
        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).as("the next connection came with no backoff")
            .hasSize(2);
    }

    @Test
    void aDifferenceThatPersistsForTwoReconciliationsForcesTheStreamToReconnectAndResync() throws Exception {
        m = MonitorRig.create(reconciliationOnly());
        FakeStream second = new FakeStream();
        FakeStream first = m.startOnline(MonitorRig.snapshot(), second);
        m.rig.fake.enqueueAt(MonitorRig.GROUPED_LIGHT,
            FakeBridge.json(200, MonitorRig.groupedLights(FakeIds.GROUPED_ROOM_1, 10.0)),
            FakeBridge.json(200, MonitorRig.groupedLights(FakeIds.GROUPED_ROOM_1, 20.0)));
        m.rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.read("scene")));

        Ticks.advanceAndAwait(m, Duration.ofMinutes(5));

        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).as("one difference is not enough").hasSize(1);

        Ticks.advanceAndAwait(m, Duration.ofMinutes(5));

        first.awaitClientGone();
        second.awaitConnected();
        m.listener.awaitCount("cache", 4);
        assertThat(m.listener.log()).as("reconciled twice, then resynced by the new connection")
            .containsExactly("cache", "online:true", "cache", "cache", "cache");
        assertThat(m.cache.current().groupedLight(FakeIds.ROOM_1).orElseThrow().dimming().brightness())
            .as("the resync replaced the reconciled 20 with the full read's 60").isEqualTo(60.0);
    }

    @Test
    void aSingleReconciliationDifferenceLeavesTheStreamAloneAndTheNextCleanRunForgetsIt() throws Exception {
        m = MonitorRig.create(reconciliationOnly());
        m.startOnline(MonitorRig.snapshot());
        m.rig.fake.enqueueAt(MonitorRig.GROUPED_LIGHT,
            FakeBridge.json(200, MonitorRig.groupedLights(FakeIds.GROUPED_ROOM_1, 10.0)),
            FakeBridge.json(200, MonitorRig.groupedLights(FakeIds.GROUPED_ROOM_1, 10.0)),
            FakeBridge.json(200, MonitorRig.groupedLights(FakeIds.GROUPED_ROOM_1, 30.0)));
        m.rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.read("scene")));

        Ticks.advanceAndAwait(m, Duration.ofMinutes(5));
        Ticks.advanceAndAwait(m, Duration.ofMinutes(5));
        Ticks.advanceAndAwait(m, Duration.ofMinutes(5));

        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).as("the stream was never torn down").hasSize(1);
        assertThat(m.listener.log()).containsExactly("cache", "online:true", "cache", "cache");
    }

    @Test
    void aReconciliationThatFindsNothingLeavesTheStreamAlone() throws Exception {
        m = MonitorRig.create(reconciliationOnly());
        m.startOnline(MonitorRig.snapshot());
        m.rig.fake.serveAlways(MonitorRig.GROUPED_LIGHT, FakeBridge.json(200, MonitorRig.read("grouped_light")));
        m.rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.read("scene")));

        Ticks.advanceAndAwait(m, Duration.ofMinutes(5));

        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).hasSize(1);
        assertThat(m.listener.log()).containsExactly("cache", "online:true");
    }

    // ---- a refused app key (H2) ----

    @Test
    void aStreamOpenThatIsRefusedIsToldAndLoggedOnceNotOnEveryRetryAndAgainAfterRecoveryAndANewRefusal()
            throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream good = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, FakeBridge.json(401, REFUSED), FakeBridge.json(403, REFUSED),
            good.reply());
        m.rig.fake.serveAlways(MonitorRig.RESOURCE, FakeBridge.json(200, MonitorRig.snapshot()));
        try (LogCapture log = LogCapture.ofRoot()) {
            m.monitor.start();
            m.listener.awaitCount("key:true", 1);
            m.loopWaiter.awaitEntries(1);
            m.rig.clock.advance(Duration.ofSeconds(1));
            m.rig.fake.awaitRequestsTo(FakeStream.PATH, 2);
            m.loopWaiter.awaitEntries(2);
            assertThat(BridgeKeyRejectedTest.errors(log)).as("the second refusal is not a change").hasSize(1);

            m.rig.clock.advance(BACKOFF_PAST);
            m.listener.awaitCount("online:true", 1);
            assertThat(m.listener.log()).containsExactly("key:true", "key:false", "cache", "online:true");

            m.rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(401, REFUSED));
            new BridgeProbe(m.probeClient, m.health).run();

            assertThat(m.listener.log()).endsWith("key:true");
            assertThat(BridgeKeyRejectedTest.errors(log)).as("one ERROR per change of state").hasSize(2);
            assertThat(log.everything()).noneMatch(line -> line.contains(ClientRig.APP_KEY));
        }
    }

    @Test
    void aFullReadThatIsRefusedIsToldAndLogged() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream stream = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, stream.reply());
        m.rig.fake.enqueueAt(MonitorRig.RESOURCE, FakeBridge.json(403, REFUSED));
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            m.monitor.start();
            m.listener.awaitCount("key:true", 1);

            assertThat(BridgeKeyRejectedTest.errors(log)).hasSize(1);
            assertThat(m.listener.log()).containsExactly("key:true");
        }
    }

    @Test
    void aProbeThatIsRefusedIsToldAndLoggedOnceHoweverOftenItRuns() throws Exception {
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());
        m.rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(401, REFUSED));
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            Ticks.advanceAndAwait(m, Duration.ofSeconds(30));
            Ticks.advanceAndAwait(m, Duration.ofSeconds(30));
            Ticks.advanceAndAwait(m, Duration.ofSeconds(30));

            assertThat(m.rig.fake.requestsTo(MonitorRig.BRIDGE)).hasSize(3);
            assertThat(m.listener.log()).containsExactly("cache", "online:true", "key:true");
            assertThat(BridgeKeyRejectedTest.errors(log)).hasSize(1);
        }
    }
}
