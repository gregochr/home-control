package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The assembler on the platform's own {@link DeviceReports}, over the real queues and store: a link thread's player
 * report and a command worker's topology never interleave their publications, whichever gets the lock first, and the
 * store's {@code seq} follows the calls. One thread is held inside its first call, with the lock, until the other has
 * been started, so each interleaving is forced and no sleep decides it.
 */
class RoomStatesConcurrentPublishTest {

    private static final ResourceId ROOM_1 = SonosKinds.room(ResourceKey.of("room_1"));
    private static final ResourceId ROOM_2 = SonosKinds.room(ResourceKey.of("room_2"));
    private static final ResourceId ROOM_3 = SonosKinds.room(ResourceKey.of("room_3"));
    private static final String LINK = "link-thread";
    private static final String WORKER = "worker-thread";

    private final FakeSonos fake = new FakeSonos();
    private final PublishRig rig = new PublishRig();
    private final AtomicReference<RoomStates> assembler = new AtomicReference<>();
    private final WatchingReports watching = new WatchingReports(() -> rig.queues, rig.store::seq,
        () -> assembler.get().catalogue().rooms().stream().anyMatch(room -> room.resource().equals(ROOM_3)));
    private long base;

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
        RoomStates states = new RoomStates(fake, watching, TestSettings.defaults(), StateLock.plain());
        assembler.set(states);
        states.start();
        states.topologyChanged(Topologies.of(1, 1, 2));
        base = rig.store.seq();
        watching.log.clear();
    }

    private Thread link() {
        PlayerReport louder = new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, 30, null, null);
        return Thread.ofPlatform().name(LINK).unstarted(() -> assembler.get()
            .playerReport(FakeIds.player(1), louder));
    }

    private Thread worker() {
        return Thread.ofPlatform().name(WORKER).unstarted(() -> assembler.get()
            .applyTopology(Topologies.of(2, 1, 3)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aLinkReportAndAWorkerTopologyPublishInOneOrderWhicheverTakesTheLockFirst(boolean linkFirst)
            throws InterruptedException {
        Thread first = linkFirst ? link() : worker();
        Thread second = linkFirst ? worker() : link();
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
        // The worker's publication keeps its order: register, live state, gone state, then catalogue-changed.
        int registered = watching.indexOf(WORKER + " register rooms/room_3");
        int live = watching.indexOf(WORKER + " report rooms/room_3");
        int gone = watching.indexOf(WORKER + " report rooms/room_2");
        int changed = watching.indexOf(WORKER + " occurrence household/home");
        assertThat(registered).isLessThan(live);
        assertThat(live).isLessThan(gone);
        assertThat(gone).isLessThan(changed);
        // The catalogue is visible after the live state and before the gone state and the occurrence.
        assertThat(watching.log.get(registered)).contains("room_3InCatalogue=false");
        assertThat(watching.log.get(live)).contains("room_3InCatalogue=false");
        assertThat(watching.log.get(gone)).contains("room_3InCatalogue=true");
        assertThat(watching.log.get(changed)).contains("room_3InCatalogue=true");
    }

    @Test
    void aReportBeforeTheFirstRegisterIsRefusedAndTheLockIsReleased() throws InterruptedException {
        FakeSonos other = new FakeSonos();
        StateLock lock = StateLock.plain();
        CommandQueues empty = rig.freshQueues();
        RoomStates unregistered = new RoomStates(other, DeviceReports.of(() -> empty), TestSettings.defaults(), lock);
        PlayerReport report = PlayerReport.empty();

        // Nothing is registered, so the first report is a bug in the caller: the platform refuses it.
        assertThatThrownBy(() -> unregistered.playerReport(FakeIds.player(1), report))
            .isInstanceOf(IllegalArgumentException.class);

        AtomicBoolean taken = new AtomicBoolean();
        Thread other1 = Thread.ofPlatform().unstarted(() -> lock.run(() -> taken.set(true)));
        other1.start();
        other1.join(Duration.ofSeconds(TestPatience.SECONDS));
        assertThat(taken).isTrue();
    }
}
