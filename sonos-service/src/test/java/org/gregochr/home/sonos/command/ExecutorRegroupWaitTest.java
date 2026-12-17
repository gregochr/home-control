package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.util.List;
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
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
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

    private static final CallResult.Refused<Void> REFUSED = new CallResult.Refused<>(
        Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800, Step.PLAY);
    private static final Outcome.Succeeded DONE = new Outcome.Succeeded(false, null);

    private SonosRig rig;
    private final List<Hold> holds = new java.util.ArrayList<>();

    @BeforeEach
    void start() {
        rig = SonosRig.grouped(1, 2, 3);
    }

    @AfterEach
    void stop() {
        holds.forEach(Hold::close);
        rig.close();
    }

    /** Holds a lock from another thread until it is released. */
    private final class Hold implements AutoCloseable {

        private final CountDownLatch held = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        Hold(Take take) throws InterruptedException {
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
            holds.add(this);
        }

        @Override
        public void close() {
            release.countDown();
        }
    }

    @FunctionalInterface
    private interface Take {

        void under(HouseholdLocks locks, Deadline deadline, HouseholdLocks.Body<Boolean> body) throws Exception;
    }

    private Hold coordinator(int room) throws InterruptedException {
        return new Hold((locks, deadline, body) -> locks.underCoordinator(FakeIds.player(room), deadline, body));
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

    private void parkedAtCoordinator(int room) {
        Eventually.await("the command to wait for room " + room + "'s coordinator lock",
            () -> rig.locks.probe().coordinatorQueueLength(FakeIds.player(room)) == 1);
    }

    private static Outcome result(CompletableFuture<? extends Outcome> started) throws Exception {
        return started.get(TestPatience.PATIENCE.toSeconds(), TimeUnit.SECONDS);
    }

    /** The household with the numbered players in the groups given, the first of each coordinating. */
    private void publish(long readSeq, int[]... groups) {
        rig.sonos.publish(Topologies.groups(readSeq, groups));
    }

    /** What a direct read of the household answers: the same groups. */
    private void directReadAnswers(long readSeq, int[]... groups) {
        rig.sonos.readsAnswer(new CallResult.Ok<>(Topologies.groups(readSeq, groups)));
    }

    private Callable<Outcome.Executed> play(int room) {
        return () -> rig.run(room, new TransportSpec(TransportSpec.Action.PLAY));
    }

    private Callable<Outcome.Executed> favourite(int room) {
        return () -> rig.run(room, new FavouriteSpec("fav_a", "FV:1", null, null));
    }

    @Test
    void aGroupVolumeWritesNothingWhenTheGroupChangedWhileItWaitedForTheVolumeLock() throws Exception {
        new Hold((locks, deadline, body) -> locks.underVolume(FakeIds.player(1), deadline, body));
        CompletableFuture<Outcome> started = inBackground(() -> rig.groupVolume(1, 40));
        Eventually.await("the group volume to wait for the volume lock",
            () -> rig.locks.probe().volumeQueueLength(FakeIds.player(1)) == 1);

        publish(5, new int[] {1, 2}, new int[] {3});
        holds.forEach(Hold::close);
        Outcome outcome = result(started);

        assertThat(problem(outcome).type()).isEqualTo(ProblemType.CONFLICT);
        assertThat(problem(outcome).extensions()).containsEntry("reason", "group-changed");
        assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("setVolume("));
    }

    @Test
    void aGroupVolumeStopsWhenTheGroupChangedWhileItWaitedForAMembersWriteLock() throws Exception {
        new Hold((locks, deadline, body) -> locks.underTopologyRead(deadline,
            () -> locks.underVolumeWrite(FakeIds.player(2), deadline, body)));
        CompletableFuture<Outcome> started = inBackground(() -> rig.groupVolume(1, 40));
        Eventually.await("the group volume to wait for room 2's write lock",
            () -> rig.locks.probe().volumeWriteQueueLength(FakeIds.player(2)) == 1);

        publish(5, new int[] {1, 2}, new int[] {3});
        holds.forEach(Hold::close);
        Outcome outcome = result(started);

        assertThat(problem(outcome).extensions()).containsEntry("reason", "group-changed");
        assertThat(rig.sonos.calls().stream().filter(call -> call.startsWith("setVolume(")).toList())
            .as("room 1 was written before the change, nothing after it").containsExactly("setVolume(1,40)");
    }

    @Test
    void aTransportCommandGoesToTheCoordinatorTheRoomHasWhenTheLockComes() throws Exception {
        coordinator(1);
        CompletableFuture<Outcome.Executed> started = inBackground(play(2));
        parkedAtCoordinator(1);

        publish(5, new int[] {1, 3}, new int[] {2});
        holds.forEach(Hold::close);

        assertThat(result(started)).isEqualTo(DONE);
        assertThat(rig.sonos.calls()).contains("play(2)").doesNotContain("play(1)");
    }

    @Test
    void aFavouriteGoesToTheCoordinatorTheRoomHasWhenTheLockComes() throws Exception {
        coordinator(1);
        CompletableFuture<Outcome.Executed> started = inBackground(favourite(2));
        parkedAtCoordinator(1);

        publish(5, new int[] {1, 3}, new int[] {2});
        holds.forEach(Hold::close);

        assertThat(result(started)).isEqualTo(DONE);
        assertThat(rig.sonos.calls()).contains("playFavourite(2)").doesNotContain("playFavourite(1)");
    }

    @Test
    void aStreamGoesToTheCoordinatorTheRoomHasWhenTheLockComes() throws Exception {
        coordinator(1);
        CompletableFuture<Outcome.Executed> started = inBackground(() -> rig.run(2,
            new StreamSpec(StreamUrls.target("http://stream.example.com/a", "Title"), null, null)));
        parkedAtCoordinator(1);

        publish(5, new int[] {1, 3}, new int[] {2});
        holds.forEach(Hold::close);

        assertThat(result(started)).isEqualTo(DONE);
        assertThat(rig.sonos.calls()).anyMatch(call -> call.startsWith("playStream(2"))
            .noneMatch(call -> call.startsWith("playStream(1"));
    }

    @Test
    void aTransportCommandForARoomThatKeepsMovingEndsAsAGroupChangeAfterThreeCoordinators() throws Exception {
        Hold first = coordinator(1);
        Hold second = coordinator(3);
        Hold third = coordinator(2);
        CompletableFuture<Outcome.Executed> started = inBackground(play(2));
        parkedAtCoordinator(1);

        publish(5, new int[] {3, 1, 2});
        first.close();
        parkedAtCoordinator(3);
        publish(6, new int[] {2}, new int[] {1, 3});
        second.close();
        parkedAtCoordinator(2);
        publish(7, new int[] {1, 2, 3});
        third.close();

        Outcome outcome = result(started);
        assertThat(problem(outcome).type()).isEqualTo(ProblemType.CONFLICT);
        assertThat(problem(outcome).extensions()).containsEntry("reason", "group-changed");
        assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("play("));
    }

    @Test
    void aTransportCommandForARoomThatLeftTheHouseholdWhileItWaitedIsGone() throws Exception {
        coordinator(1);
        CompletableFuture<Outcome.Executed> started = inBackground(play(2));
        parkedAtCoordinator(1);

        publish(5, new int[] {1, 3});
        holds.forEach(Hold::close);

        assertThat(result(started)).isEqualTo(DeviceOutcomes.gone());
        assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("play("));
    }

    @Test
    void aTransportCommandForARoomWhoseGroupLostItsCoordinatorWhileItWaitedHasNoCoordinator() throws Exception {
        coordinator(1);
        CompletableFuture<Outcome.Executed> started = inBackground(play(2));
        parkedAtCoordinator(1);

        Topology flat = Topologies.grouped(5, 1, 2, 3);
        rig.sonos.publish(new Topology(flat.players(), List.of(new Group(null, flat.groups().get(0).members())),
            flat.nonRooms(), flat.vanished(), 5));
        holds.forEach(Hold::close);

        assertThat(result(started)).isEqualTo(DeviceOutcomes.noCoordinator());
        assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("play("));
    }

    @Test
    void aFavouriteForARoomThatLeftTheHouseholdWhileItWaitedIsGone() throws Exception {
        coordinator(1);
        CompletableFuture<Outcome.Executed> started = inBackground(favourite(2));
        parkedAtCoordinator(1);

        publish(5, new int[] {1, 3});
        holds.forEach(Hold::close);

        assertThat(problem(result(started)).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("playFavourite("));
    }

    @Test
    void theRetryAfterARefusalChecksTheGroupWithADirectReadOnceTheNewCoordinatorsLockIsHeld() throws Exception {
        rig.sonos.failNext(Step.PLAY, 1, REFUSED);
        directReadAnswers(7, new int[] {3, 1, 2});
        coordinator(3);
        CompletableFuture<Outcome.Executed> started = inBackground(play(2));
        parkedAtCoordinator(3);

        // The room moves again while the retry waits: the direct read under the lock finds it on room 2.
        directReadAnswers(8, new int[] {2}, new int[] {1, 3});
        directReadAnswers(9, new int[] {2}, new int[] {1, 3});
        holds.forEach(Hold::close);

        assertThat(result(started)).isEqualTo(DONE);
        assertThat(rig.sonos.calls()).contains("play(1)", "play(2)").doesNotContain("play(3)");
    }

    @Test
    void aRefusalFromACoordinatorTheHoldFollowedTheRoomToIsRetriedOnTheOneAFreshReadFinds() throws Exception {
        rig.sonos.failNext(Step.PLAY, 3, REFUSED);
        coordinator(1);
        CompletableFuture<Outcome.Executed> started = inBackground(play(2));
        parkedAtCoordinator(1);

        // The room moves to 3 while the command waits, so the hold sends to 3, which refuses; the fresh read then
        // finds the room back on 1, which is the coordinator the command started with but not the one that refused.
        publish(5, new int[] {3, 1, 2});
        directReadAnswers(7, new int[] {1, 2, 3});
        directReadAnswers(8, new int[] {1, 2, 3});
        holds.forEach(Hold::close);

        assertThat(result(started)).isEqualTo(DONE);
        assertThat(rig.sonos.calls()).containsExactly("play(3)", "readTopology(2)", "readTopology(2)", "play(1)");
    }

    @Test
    void aRefusedFavouriteFromACoordinatorTheHoldFollowedTheRoomToIsRetriedOnTheOneAFreshReadFinds()
        throws Exception {
        rig.sonos.failNext(Step.PLAY, 3, REFUSED);
        coordinator(1);
        CompletableFuture<Outcome.Executed> started = inBackground(favourite(2));
        parkedAtCoordinator(1);

        publish(5, new int[] {3, 1, 2});
        directReadAnswers(7, new int[] {1, 2, 3});
        directReadAnswers(8, new int[] {1, 2, 3});
        holds.forEach(Hold::close);

        assertThat(result(started)).isEqualTo(DONE);
        assertThat(rig.sonos.calls()).contains("playFavourite(3)", "playFavourite(1)");
    }

    @Test
    void theRetryAfterARefusalEndsAsAGroupChangeWhenTheRoomKeepsMoving() throws Exception {
        rig.sonos.failNext(Step.PLAY, 1, REFUSED);
        directReadAnswers(7, new int[] {3, 1, 2});
        Hold third = coordinator(3);
        Hold second = coordinator(2);
        CompletableFuture<Outcome.Executed> started = inBackground(play(2));
        parkedAtCoordinator(3);

        directReadAnswers(8, new int[] {2}, new int[] {1, 3});
        third.close();
        parkedAtCoordinator(2);
        directReadAnswers(9, new int[] {1, 2, 3});
        second.close();

        Outcome outcome = result(started);
        assertThat(problem(outcome).extensions()).containsEntry("reason", "group-changed");
        assertThat(rig.sonos.calls()).containsExactly("play(1)", "readTopology(2)", "readTopology(2)",
            "readTopology(2)");
    }

    @Test
    void theRetryOfARefusedFavouriteChecksTheGroupWithADirectReadOnceTheNewCoordinatorsLockIsHeld()
        throws Exception {
        rig.sonos.failNext(Step.PLAY, 1, REFUSED);
        directReadAnswers(7, new int[] {3, 1, 2});
        coordinator(3);
        CompletableFuture<Outcome.Executed> started = inBackground(favourite(2));
        parkedAtCoordinator(3);

        directReadAnswers(8, new int[] {2}, new int[] {1, 3});
        directReadAnswers(9, new int[] {2}, new int[] {1, 3});
        holds.forEach(Hold::close);

        assertThat(result(started)).isEqualTo(DONE);
        assertThat(rig.sonos.calls()).contains("playFavourite(1)", "playFavourite(2)")
            .doesNotContain("playFavourite(3)");
    }
}
