package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** {@code reconcileNow}: one reconciliation at a time, on request, and none after the monitor is closed. */
class ReconcileNowTest {

    private final CountDownLatch release = new CountDownLatch(1);
    private MonitorRig m;

    @BeforeEach
    void online() throws Exception {
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());
        m.rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.read("scene")));
        for (String type : new String[] {"room", "zone", "device", "light"}) {
            m.rig.fake.serveAlways(MonitorRig.RESOURCE + "/" + type, FakeBridge.json(200, MonitorRig.read(type)));
        }
    }

    @AfterEach
    void stop() {
        release.countDown();
        m.close();
    }

    private void serveGroupedLights() {
        m.rig.fake.serveAlways(MonitorRig.GROUPED_LIGHT,
            FakeBridge.json(200, MonitorRig.groupedLights(FakeIds.GROUPED_ROOM_1, 10.0)));
    }

    @Test
    void itReadsTheBridgeOnceAndFixesTheCache() throws Exception {
        serveGroupedLights();

        m.monitor.reconcileNow();

        assertThat(m.monitor.awaitBackground(TestPatience.PATIENCE)).isTrue();
        assertThat(m.rig.fake.requestsTo(MonitorRig.GROUPED_LIGHT)).hasSize(1);
        assertThat(m.rig.fake.requestsTo(MonitorRig.SCENE)).hasSize(1);
        assertThat(m.rig.fake.requestsTo(MonitorRig.RESOURCE + "/room")).as("the wider topology read").hasSize(1);
        assertThat(m.cache.current().groupedLight(FakeIds.ROOM_1).orElseThrow().dimming().brightness())
            .isEqualTo(10.0);
    }

    @Test
    void aSecondRequestWhileOneIsRunningStartsNothingMore() throws Exception {
        m.rig.fake.enqueueAt(MonitorRig.GROUPED_LIGHT, FakeBridge.holdUntil(release, FakeBridge.json(200,
            MonitorRig.groupedLights(FakeIds.GROUPED_ROOM_1, 10.0))));
        m.monitor.reconcileNow();
        m.rig.fake.awaitRequestsTo(MonitorRig.GROUPED_LIGHT, 1);

        m.monitor.reconcileNow();
        m.monitor.reconcileNow();
        release.countDown();

        assertThat(m.monitor.awaitBackground(TestPatience.PATIENCE)).isTrue();
        assertThat(m.rig.fake.requestsTo(MonitorRig.GROUPED_LIGHT)).hasSize(1);
    }

    @Test
    void aRequestAfterOneHasFinishedStartsAnother() throws Exception {
        serveGroupedLights();
        m.monitor.reconcileNow();
        assertThat(m.monitor.awaitBackground(TestPatience.PATIENCE)).isTrue();

        m.monitor.reconcileNow();

        assertThat(m.monitor.awaitBackground(TestPatience.PATIENCE)).isTrue();
        assertThat(m.rig.fake.requestsTo(MonitorRig.GROUPED_LIGHT)).hasSize(2);
    }

    @Test
    void itDoesNothingOnceTheMonitorIsClosed() throws Exception {
        serveGroupedLights();
        m.monitor.close();

        m.monitor.reconcileNow();

        assertThat(m.monitor.awaitBackground(TestPatience.PATIENCE)).isTrue();
        assertThat(m.rig.fake.requestsTo(MonitorRig.GROUPED_LIGHT)).isEmpty();
    }
}
