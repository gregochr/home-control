package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A regroup is published by the link without the topology lock, so the group a command read under T for reading can be
 * stale once it has waited for a lock. Each lock is held here from another thread, the command is seen parked at it,
 * and only then is the group changed (a link thread does that with no lock): the command must act on the group the
 * room is in when the lock comes.
 */
class ExecutorRegroupWaitTest {

    private SonosRig rig;
    private CountDownLatch release;

    @BeforeEach
    void start() {
        rig = SonosRig.grouped(1, 2, 3);
        release = new CountDownLatch(1);
    }

    @AfterEach
    void stop() {
        release.countDown();
        rig.close();
    }

    /** Holds a lock from another thread until {@link #release} is counted down. */
    private void hold(Take take) throws InterruptedException {
        CountDownLatch held = new CountDownLatch(1);
        Thread.ofVirtual().start(() -> {
            try {
                take.under(rig.locks, Deadline.after(Ticker.system(), TestPatience.NETWORK), () -> {
                    held.countDown();
                    return release.await(TestPatience.PATIENCE.toSeconds(), TimeUnit.SECONDS);
                });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(held.await(TestPatience.PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
    }

    @FunctionalInterface
    private interface Take {

        void under(HouseholdLocks locks, Deadline deadline, HouseholdLocks.Body<Boolean> body) throws Exception;
    }

    private static <T> CompletableFuture<T> inBackground(Callable<T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return work.call();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private Outcome finish(CompletableFuture<? extends Outcome> started) throws Exception {
        release.countDown();
        return started.get(TestPatience.PATIENCE.toSeconds(), TimeUnit.SECONDS);
    }

    @Test
    void aGroupVolumeWritesNothingWhenTheGroupChangedWhileItWaitedForTheVolumeLock() throws Exception {
        hold((locks, deadline, body) -> locks.underVolume(FakeIds.player(1), deadline, body));
        CompletableFuture<Outcome> started = inBackground(() -> rig.groupVolume(1, 40));
        Eventually.await("the group volume to wait for the volume lock",
            () -> rig.locks.probe().volumeQueueLength(FakeIds.player(1)) == 1);

        rig.sonos.publish(Topologies.groups(5, new int[] {1, 2}, new int[] {3}));
        Outcome outcome = finish(started);

        assertThat(problem(outcome).type()).isEqualTo(ProblemType.CONFLICT);
        assertThat(problem(outcome).extensions()).containsEntry("reason", "group-changed");
        assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("setVolume("));
    }

    @Test
    void aGroupVolumeStopsWhenTheGroupChangedWhileItWaitedForAMembersWriteLock() throws Exception {
        hold((locks, deadline, body) -> locks.underTopologyRead(deadline,
            () -> locks.underVolumeWrite(FakeIds.player(2), deadline, body)));
        CompletableFuture<Outcome> started = inBackground(() -> rig.groupVolume(1, 40));
        Eventually.await("the group volume to wait for room 2's write lock",
            () -> rig.locks.probe().volumeWriteQueueLength(FakeIds.player(2)) == 1);

        rig.sonos.publish(Topologies.groups(5, new int[] {1, 2}, new int[] {3}));
        Outcome outcome = finish(started);

        assertThat(problem(outcome).extensions()).containsEntry("reason", "group-changed");
        assertThat(rig.sonos.calls().stream().filter(call -> call.startsWith("setVolume(")).toList())
            .as("room 1 was written before the change, nothing after it").containsExactly("setVolume(1,40)");
    }

    @Test
    void aTransportCommandGoesToTheCoordinatorTheRoomHasWhenTheLockComes() throws Exception {
        hold((locks, deadline, body) -> locks.underCoordinator(FakeIds.player(1), deadline, body));
        CompletableFuture<Outcome.Executed> started = inBackground(
            () -> rig.run(2, new TransportSpec(TransportSpec.Action.PLAY)));
        Eventually.await("the play to wait for the coordinator's lock",
            () -> rig.locks.probe().coordinatorQueueLength(FakeIds.player(1)) == 1);

        rig.sonos.publish(Topologies.groups(5, new int[] {1, 3}, new int[] {2}));
        Outcome outcome = finish(started);

        assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(rig.sonos.calls()).contains("play(2)").doesNotContain("play(1)");
    }

    @Test
    void aFavouriteGoesToTheCoordinatorTheRoomHasWhenTheLockComes() throws Exception {
        hold((locks, deadline, body) -> locks.underCoordinator(FakeIds.player(1), deadline, body));
        CompletableFuture<Outcome.Executed> started = inBackground(
            () -> rig.run(2, new FavouriteSpec("fav_a", "FV:1", null, null)));
        Eventually.await("the play to wait for the coordinator's lock",
            () -> rig.locks.probe().coordinatorQueueLength(FakeIds.player(1)) == 1);

        rig.sonos.publish(Topologies.groups(5, new int[] {1, 3}, new int[] {2}));
        Outcome outcome = finish(started);

        assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(rig.sonos.calls()).contains("playFavourite(2)").doesNotContain("playFavourite(1)");
    }

    @Test
    void aStreamGoesToTheCoordinatorTheRoomHasWhenTheLockComes() throws Exception {
        hold((locks, deadline, body) -> locks.underCoordinator(FakeIds.player(1), deadline, body));
        CompletableFuture<Outcome.Executed> started = inBackground(() -> rig.run(2,
            new StreamSpec(StreamUrls.target("http://stream.example.com/a", "Title"), null, null)));
        Eventually.await("the play to wait for the coordinator's lock",
            () -> rig.locks.probe().coordinatorQueueLength(FakeIds.player(1)) == 1);

        rig.sonos.publish(Topologies.groups(5, new int[] {1, 3}, new int[] {2}));
        Outcome outcome = finish(started);

        assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(rig.sonos.calls()).anyMatch(call -> call.startsWith("playStream(2"))
            .noneMatch(call -> call.startsWith("playStream(1"));
    }
}
