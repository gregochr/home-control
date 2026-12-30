package org.gregochr.home.hue.bridge;

import static org.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.assertThat;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.platform.core.testing.TestPatience;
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
        assertThat(m.health.mark() - m.health.generation()).as("the forced reconnect and the end of its teardown")
            .isGreaterThanOrEqualTo(2);
        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).as("the next connection came with no backoff")
            .hasSize(2);
    }

    @Test
    void aFullReadOnAConnectionEndedWhileItRanIsNotHeardAndTheStreamIsLetGo() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream stream = new FakeStream();
        CountDownLatch release = new CountDownLatch(1);
        m.rig.fake.enqueueAt(FakeStream.PATH, stream.reply());
        m.rig.fake.serveAlways(MonitorRig.RESOURCE,
            FakeBridge.holdUntil(release, FakeBridge.json(200, MonitorRig.snapshot())));
        m.monitor.start();
        m.rig.fake.awaitRequestsTo(MonitorRig.RESOURCE, 1);
        // the loop is not signalled: only the session's own look at its connection can stop it
        m.health.onForcedReconnect(() -> { });
        m.health.forceReconnect();

        release.countDown();

        stream.awaitClientGone();
        // what was read is shown, as a full read always was, and says nothing of the bridge being heard or online
        m.listener.awaitCount("cache", 1);
        assertThat(m.listener.log()).doesNotContain("online:true");
        assertThat(m.listener.stream()).contains("lost").doesNotContain("heard");
    }

    @Test
    void aReconnectForcedAsTheReadWasAboutToCountBringsTheNextConnectionAtOnce() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream first = new FakeStream();
        CountDownLatch release = new CountDownLatch(1);
        m.rig.fake.enqueueAt(FakeStream.PATH, first.reply(), new FakeStream().reply());
        m.rig.fake.serveAlways(MonitorRig.RESOURCE,
            FakeBridge.holdUntil(release, FakeBridge.json(200, MonitorRig.snapshot())));
        m.monitor.start();
        m.rig.fake.awaitRequestsTo(MonitorRig.RESOURCE, 1);
        // held here, the health lets the session get as far as counting its read and no further
        long holder = Thread.currentThread().threadId();
        synchronized (m.health) {
            release.countDown();
            await().atMost(TestPatience.NETWORK).until(() -> blockedBy(holder, "resync"));
            m.health.forceReconnect();
        }

        first.awaitClientGone();
        m.rig.fake.awaitRequestsTo(FakeStream.PATH, 2);
    }

    private static boolean blockedBy(long holder, String method) {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        return Arrays.stream(threads.getThreadInfo(threads.getAllThreadIds(), Integer.MAX_VALUE))
            .anyMatch(info -> info != null && info.getLockOwnerId() == holder
                && Arrays.stream(info.getStackTrace()).anyMatch(frame -> frame.getMethodName().equals(method)));
    }

    @Test
    void aDifferenceThatPersistsForTwoReconciliationsForcesTheStreamToReconnectAndResync() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream second = new FakeStream();
        FakeStream first = m.startOnline(MonitorRig.snapshot(), second);
        m.rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(200, MonitorRig.OK));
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
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());
        m.rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(200, MonitorRig.OK));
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
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());
        m.rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(200, MonitorRig.OK));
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
