package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import ch.qos.logback.classic.Level;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The reconciler says in its log when it is reconnecting the event stream, and says nothing of it when it is not. */
class ReconcilerReconnectLogTest {

    private final BridgeCache cache = new BridgeCache(ClientRig.BRIDGE_ID);
    private final BridgeHealth health = new BridgeHealth(new RecordingListener());
    private final AtomicInteger reconnects = new AtomicInteger();
    private ClientRig rig;
    private Reconciler reconciler;

    @BeforeEach
    void start() throws Exception {
        rig = ClientRig.start();
        reconciler = new Reconciler(rig.client(ClientRig.timings(TestPatience.SOCKET)), cache, health);
        health.onForcedReconnect(reconnects::incrementAndGet);
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private void serveGroupedLights(double... brightness) {
        rig.fake.enqueueAt(MonitorRig.GROUPED_LIGHT, Arrays.stream(brightness)
            .mapToObj(value -> FakeBridge.json(200, MonitorRig.groupedLights(FakeIds.GROUPED_ROOM_1, value)))
            .toArray(FakeBridge.Reply[]::new));
        rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.read("scene")));
    }

    private static List<String> infoLines(LogCapture log) {
        return log.events().stream().filter(event -> event.getLevel() == Level.INFO)
            .map(event -> event.getFormattedMessage()).toList();
    }

    @Test
    void aFirstDifferenceIsLoggedWithoutSayingThatItIsReconnecting() {
        serveGroupedLights(10.0);

        try (LogCapture log = LogCapture.of(Reconciler.class)) {
            reconciler.run();

            assertThat(infoLines(log)).hasSize(1).first().asString().contains("1 difference(s) in grouped_light")
                .doesNotContain("reconnect");
        }
        assertThat(reconnects).hasValue(0);
    }

    @Test
    void aDifferenceThatPersistsIsLoggedAndThenTheLogSaysTheStreamIsBeingReconnected() {
        serveGroupedLights(10.0, 20.0);
        reconciler.run();

        try (LogCapture log = LogCapture.of(Reconciler.class)) {
            reconciler.run();

            assertThat(infoLines(log)).hasSize(2);
            assertThat(infoLines(log).get(0)).contains("1 difference(s) in grouped_light");
            assertThat(infoLines(log).get(1)).isEqualTo("Reconciliation is reconnecting the event stream: "
                + "a difference persisted across two runs");
        }
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void aTopologyReadThatFindsADifferenceSaysItIsReconnectingAtOnce() {
        for (String type : List.of("room", "zone", "device", "light", "scene")) {
            rig.fake.serveAlways(MonitorRig.RESOURCE + "/" + type, FakeBridge.json(200, MonitorRig.read(type)));
        }
        rig.fake.serveAlways(MonitorRig.GROUPED_LIGHT,
            FakeBridge.json(200, MonitorRig.groupedLights(FakeIds.GROUPED_ROOM_1, 10.0)));

        try (LogCapture log = LogCapture.of(Reconciler.class)) {
            reconciler.runTopology();

            assertThat(infoLines(log)).hasSize(2);
            assertThat(infoLines(log).get(1)).isEqualTo("Reconciliation is reconnecting the event stream: "
                + "the topology read found a difference");
        }
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void theStreamIsSaidToBeLostBeforeTheCorrectedValuesAreTold() {
        List<String> told = new CopyOnWriteArrayList<>();
        BridgeHealth ordered = new BridgeHealth(new BridgeStatusListener() {
            @Override
            public void online(boolean online) {
            }

            @Override
            public void tlsFailed(boolean failed) {
            }

            @Override
            public void keyRejected(boolean rejected) {
            }

            @Override
            public void streamLost() {
                told.add("lost");
            }

            @Override
            public void cacheChanged(CacheView view) {
                told.add("cache");
            }
        });
        ordered.onForcedReconnect(reconnects::incrementAndGet);
        serveGroupedLights(10.0, 20.0);
        Reconciler second = new Reconciler(rig.client(ClientRig.timings(TestPatience.SOCKET)), cache, ordered);
        second.run();
        assertThat(told).containsExactly("cache");
        told.clear();

        second.run();

        assertThat(told).startsWith("lost", "cache");
    }

    @Test
    void aRunThatFindsNothingLogsNothingAtInfo() {
        rig.fake.serveAlways(MonitorRig.GROUPED_LIGHT, FakeBridge.json(200, MonitorRig.read("grouped_light")));
        rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, MonitorRig.read("scene")));

        try (LogCapture log = LogCapture.of(Reconciler.class)) {
            reconciler.run();

            assertThat(infoLines(log)).isEmpty();
        }
    }
}
