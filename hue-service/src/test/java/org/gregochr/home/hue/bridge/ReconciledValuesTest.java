package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

/**
 * A value that reconciliation corrects changed at an unknown moment, so where it forces a reconnect the stream is said
 * to be lost before the value is merged, and the reconnect that restores it follows whatever happens next (ADR-0045).
 */
class ReconciledValuesTest {

    private static final String ROOM = MonitorRig.RESOURCE + "/room";
    private static final String ZONE = MonitorRig.RESOURCE + "/zone";
    private static final String RENAMED = "Renamed";

    private final CountDownLatch release = new CountDownLatch(1);
    private final BridgeCache cache = new BridgeCache(ClientRig.BRIDGE_ID);
    private final AtomicInteger reconnects = new AtomicInteger();
    /** One entry for each view told that has the corrected name: whether the stream was then said to be lost. */
    private final List<Boolean> correctedToldAsLost = new ArrayList<>();
    private boolean lost;
    /** The same for each view told that has a corrected scene, which the wider read asks for last. */
    private final List<Boolean> laterToldAsLost = new ArrayList<>();
    private int losses;
    private Runnable atTheLoss = () -> { };
    private boolean keyRefused;
    private volatile Runnable atTheView = () -> { };
    private final BridgeHealth health = new BridgeHealth(new BridgeStatusListener() {
        @Override
        public void online(boolean online) {
        }

        @Override
        public void tlsFailed(boolean failed) {
        }

        @Override
        public void keyRejected(boolean rejected) {
            // the reads that follow it succeed, and say the key is good again
            keyRefused |= rejected;
        }

        @Override
        public void streamLost() {
            lost = true;
            losses++;
            atTheLoss.run();
        }

        @Override
        public void caughtUp(CacheView view) {
            lost = false;
            cacheChanged(view);
        }

        @Override
        public void cacheChanged(CacheView view) {
            Runnable once = atTheView;
            atTheView = () -> { };
            once.run();
            if (view.scenes().stream().anyMatch(scene -> RENAMED.equals(scene.metadata().name()))) {
                laterToldAsLost.add(lost);
            }
            if (view.rooms().stream().anyMatch(room -> RENAMED.equals(room.metadata().name()))) {
                correctedToldAsLost.add(lost);
            }
        }
    });
    private ClientRig rig;
    private Reconciler reconciler;

    @BeforeEach
    void readTheFixture() throws Exception {
        rig = ClientRig.start();
        reconciler = new Reconciler(rig.client(ClientRig.timings(TestPatience.SOCKET)), cache, health);
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
        health.onForcedReconnect(reconnects::incrementAndGet);
        for (String type : List.of("zone", "device", "light", "grouped_light", "scene")) {
            rig.fake.serveAlways(MonitorRig.RESOURCE + "/" + type, FakeBridge.json(200, MonitorRig.read(type)));
        }
        // the first type the wider read asks for differs
        ObjectNode rooms = (ObjectNode) BridgeJson.mapper().readTree(MonitorRig.read("room"));
        ((ObjectNode) rooms.path("data").get(0).path("metadata")).put("name", RENAMED);
        rig.fake.serveAlways(ROOM, FakeBridge.json(200, rooms.toString()));
    }

    @AfterEach
    void stop() {
        release.countDown();
        rig.close();
    }

    private boolean corrected() {
        return cache.current().rooms().stream().anyMatch(room -> RENAMED.equals(room.metadata().name()));
    }

    /** A batch of events about a light, which names nothing that the read corrects. */
    private void anotherLightChanges() {
        ObjectNode update = BridgeJson.mapper().createObjectNode();
        update.put("id", cache.current().lights().get(0).id()).put("type", "light");
        update.putObject("dimming").put("brightness", 1.5);
        cache.apply(List.of(new CacheEvent(CacheEvent.Kind.UPDATE, update)));
    }

    private Thread reconcileHeldAtTheSecondType() throws InterruptedException {
        rig.fake.enqueueAt(ZONE, FakeBridge.holdUntil(release, FakeBridge.json(200, MonitorRig.read("zone"))));
        Thread running = new Thread(reconciler::runTopology);
        running.start();
        rig.fake.awaitRequestsTo(ZONE, 1);
        return running;
    }

    private static void finished(Thread running) throws InterruptedException {
        running.join(TestPatience.NETWORK.toMillis());
        assertThat(running.isAlive()).isFalse();
    }

    @Test
    void anEventToldBeforeTheSecondTypeIsReadDoesNotTellACorrectedValueAsKnown() throws Exception {
        Thread running = reconcileHeldAtTheSecondType();

        anotherLightChanges();
        health.cacheChanged(cache::current);

        assertThat(correctedToldAsLost).containsExactly(true);
        release.countDown();
        finished(running);
        assertThat(correctedToldAsLost).containsOnly(true);
        assertThat(losses).isPositive();
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void aCorrectionAfterTheStreamCaughtUpInTheMiddleOfTheRunIsNotToldAsKnown() throws Exception {
        // a later type differs too
        ObjectNode scenes = (ObjectNode) BridgeJson.mapper().readTree(MonitorRig.read("scene"));
        ((ObjectNode) scenes.path("data").get(0).path("metadata")).put("name", RENAMED);
        rig.fake.serveAlways(MonitorRig.SCENE, FakeBridge.json(200, scenes.toString()));
        Thread running = reconcileHeldAtTheSecondType();

        assertThat(BridgeKit.caughtUp(health, cache::current, health.connection())).isTrue();
        assertThat(lost).as("the catch-up restored what was said to be lost").isFalse();
        release.countDown();
        finished(running);

        assertThat(laterToldAsLost).isNotEmpty().containsOnly(true);
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void aMergeDroppedBecauseTheCacheMovedAfterTheLossStillReconnects() {
        atTheLoss = () -> {
            atTheLoss = () -> { };
            anotherLightChanges();
        };

        reconciler.runTopology();

        assertThat(corrected()).as("the read is older than the event, so it was dropped").isFalse();
        assertThat(losses).isPositive();
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void anInterruptionAfterTheLossStillReconnects() throws Exception {
        Thread running = reconcileHeldAtTheSecondType();

        running.interrupt();
        finished(running);

        assertThat(losses).isPositive();
        assertThat(reconnects).hasValue(1);
    }

    /** Events are being told, one slowly and one behind it, as reconciliation finds what it must correct. */
    @Test
    void aViewQueuedBeforeTheLossDoesNotTellTheCorrectedValueAsKnown() throws Exception {
        CountDownLatch telling = new CountDownLatch(1);
        CountDownLatch slow = new CountDownLatch(1);
        atTheView = () -> {
            telling.countDown();
            try {
                assertThat(slow.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        };
        Thread stream = new Thread(() -> health.cacheChanged(cache::current));
        stream.start();
        assertThat(telling.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();
        health.cacheChanged(cache::current);

        reconciler.runTopology();
        assertThat(corrected()).isTrue();
        slow.countDown();
        finished(stream);

        assertThat(correctedToldAsLost).isNotEmpty().containsOnly(true);
    }

    @Test
    void aFirstDifferenceOfAPeriodicRunIsNoLoss() {
        ObjectNode grouped = (ObjectNode) BridgeJson.mapper().readTree(MonitorRig.read("grouped_light"));
        ((ObjectNode) grouped.path("data").get(0)).putObject("dimming").put("brightness", 3.5);
        rig.fake.serveAlways(MonitorRig.GROUPED_LIGHT, FakeBridge.json(200, grouped.toString()));
        long before = cache.version();

        reconciler.run();

        assertThat(cache.version()).as("the difference was merged").isGreaterThan(before);
        assertThat(losses).isZero();
        assertThat(reconnects).hasValue(0);
    }

    @Test
    void aReadThatIsRefusedTheKeyIsNotedByTheBridgesHealth() {
        rig.fake.serveAlways(ROOM, FakeBridge.json(403, "{}"));

        reconciler.runTopology();

        assertThat(keyRefused).isTrue();
    }
}
