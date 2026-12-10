package org.gregochr.home.hue.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The catalogue service on the platform's own {@link DeviceReports}, over the real queues and store: a bridge cache
 * change and a command worker's snapshot never interleave their publications, whichever takes the monitor first, and
 * the store's {@code seq} follows the calls. One thread is held inside its first call, with the monitor, until the
 * other has been started, so each interleaving is forced and no sleep decides it.
 */
class CatalogueServiceConcurrentPublishTest {

    private static final Instant AT = Instant.parse("2026-12-07T20:00:00Z");
    private static final String BRIDGE = "bridge-thread";
    private static final String WORKER = "worker-thread";

    private final PublishRig rig = new PublishRig();
    private final AtomicReference<CatalogueService> service = new AtomicReference<>();

    private final WatchingReports watching = new WatchingReports(() -> rig.queues, rig.store::seq,
        () -> service.get().catalogue().isPresent());
    private long base;
    private Catalogue.Group room;

    static void await(CountDownLatch latch) {
        try {
            if (!latch.await(TestPatience.SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for a latch");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted", e);
        }
    }

    @BeforeEach
    void start() {
        CatalogueService own = new CatalogueService(Pins.NONE, watching);
        service.set(own);
        own.start();
        own.online(true);
        base = rig.store.seq();
        CatalogueService spare = new CatalogueService(Pins.NONE, new RecordingReports());
        spare.cacheChanged(Fx.view());
        room = spare.catalogue().orElseThrow().group(Fx.ROOM_1).orElseThrow();
        watching.log.clear();
    }

    private Thread bridge() {
        return Thread.ofPlatform().name(BRIDGE).unstarted(() -> service.get().cacheChanged(Fx.view()));
    }

    private Thread worker() {
        return Thread.ofPlatform().name(WORKER).unstarted(() -> service.get().snapshotTaken(room,
            new Snapshot(AT, Map.of())));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aCacheChangeAndASnapshotPublishInOneOrderWhicheverTakesTheMonitorFirst(boolean bridgeFirst)
            throws InterruptedException {
        Thread first = bridgeFirst ? bridge() : worker();
        Thread second = bridgeFirst ? worker() : bridge();
        watching.held = first.getName();
        watching.armed.set(true);

        first.start();
        await(watching.entered);
        second.start();
        watching.release.countDown();
        first.join(Duration.ofSeconds(TestPatience.SECONDS));
        second.join(Duration.ofSeconds(TestPatience.SECONDS));

        // One thread's calls are all made before the other's.
        List<String> threads = watching.log.stream().map(line -> line.substring(0, line.indexOf(' '))).toList();
        assertThat(threads.stream().distinct().toList()).containsExactly(first.getName(), second.getName());
        assertThat(threads.indexOf(second.getName())).isEqualTo(threads.lastIndexOf(first.getName()) + 1);
        // The store's seq followed the calls, in the order they were made.
        watching.assertSeqFollowsTheCalls(base);
        // The cache change keeps its order: register, live state, catalogue, gone and home, catalogue-changed.
        int registered = watching.indexOf(BRIDGE + " register rooms/room_1");
        int live = watching.indexOf(BRIDGE + " report rooms/room_1");
        int home = watching.indexOf(BRIDGE + " report bridge/home");
        int changed = watching.indexOf(BRIDGE + " occurrence bridge/home");
        assertThat(registered).isLessThan(live);
        assertThat(live).isLessThan(home);
        assertThat(home).isLessThan(changed);
        assertThat(watching.log.get(registered)).contains("catalogue=false");
        assertThat(watching.log.get(live)).contains("catalogue=false");
        assertThat(watching.log.get(home)).contains("catalogue=true");
        assertThat(watching.log.get(changed)).contains("catalogue=true");
        // Whichever came first, the room's last state carries the snapshot.
        StateStore store = rig.store;
        assertThat(((GroupState) store.get(Fx.ROOM_1).reported()).snapshotAt()).isEqualTo(AT);
    }

    @Test
    void aReportBeforeTheFirstRegisterIsRefusedAndTheMonitorIsReleased() throws InterruptedException {
        CommandQueues empty = rig.freshQueues();
        CatalogueService unregistered = new CatalogueService(Pins.NONE, DeviceReports.of(() -> empty));

        // start() was never called, so bridge/home is not registered: the platform refuses the first report.
        assertThatThrownBy(() -> unregistered.online(true)).isInstanceOf(IllegalArgumentException.class);

        AtomicBoolean taken = new AtomicBoolean();
        Thread other = Thread.ofPlatform().unstarted(() -> {
            synchronized (unregistered) {
                taken.set(true);
            }
        });
        other.start();
        other.join(Duration.ofSeconds(TestPatience.SECONDS));
        assertThat(taken).isTrue();
    }
}
