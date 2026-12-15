package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.command.VolumeStepSpec.Direction;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.VolumeValue;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/**
 * Finding B8 (docs/H5-REVIEW.md): the volume lock V is keyed by the coordinator read from the topology, and a link
 * thread changes that topology without T when a speaker is regrouped outside the service. Two commands for one member
 * room can then hold different Vs, both pass the applied ledger's check, and the older write can land last, however
 * short the gap between the check and the write is made, because the write is a whole SOAP round trip. What orders them
 * is W of the room: the check, the device write and the record are one step under it. Every schedule here is driven by
 * gates inside the device calls and by lock queues, never by time.
 *
 * <p>Players 1 and 2 start in one group (1 coordinating), player 3 alone. Player 2 is then moved into player 3's group.
 */
class VolumeRegroupRaceTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);
    private static final PlayerId THREE = FakeIds.player(3);

    private static SonosRig rig() {
        return prepared(SonosRig.of(1, 2, 3));
    }

    private static SonosRig prepared(SonosRig rig) {
        rig.sonos.publish(Topologies.groups(2, new int[] {1, 2}, new int[] {3}));
        return rig;
    }

    private static void regroup(SonosRig rig, PlayerId player, PlayerId coordinator) {
        rig.sonos.publish(Topologies.moved(rig.sonos.topology().orElseThrow(), player, coordinator));
    }

    /** Runs {@code action} once, the first time the fake device is asked for exactly {@code call}. */
    private static void onFirst(SonosRig rig, String call, Runnable action) {
        AtomicBoolean done = new AtomicBoolean();
        rig.sonos.onCall(text -> {
            if (text.equals(call) && done.compareAndSet(false, true)) {
                action.run();
            }
        });
    }

    private static Outcome awaitFinal(SonosRig rig, CommandId id) {
        try {
            return rig.await(id).outcome();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void aGroupVolumeWhoseMemberWasRegroupedAndWrittenByANewerSetVolumeDuringItsFirstWriteSkipsThatMember()
        throws Exception {
        try (SonosRig rig = rig()) {
            // The group volume (older) is accepted first. Inside its device call for player 1, which it makes under
            // T for reading, V of player 1 and W of player 1, player 2 is moved to player 3's group and a newer
            // set-volume for player 2 runs to the end (V of player 3, W of player 2).
            AtomicReference<Outcome> newerOutcome = new AtomicReference<>();
            onFirst(rig, "setVolume(1,40)", () -> {
                regroup(rig, TWO, THREE);
                newerOutcome.set(awaitFinal(rig, rig.commands.setVolume("room_2", Bodies.value(10),
                    SonosRig.CLIENT)));
            });
            CommandId older = rig.commands.groupVolume("room_1", Bodies.value(40), SonosRig.CLIENT);

            Outcome olderOutcome = rig.await(older).outcome();

            assertThat(newerOutcome.get()).isInstanceOf(Outcome.Succeeded.class);
            assertThat(olderOutcome).as("player 1 was written, player 2 skipped as stale")
                .isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.volumeNow(2)).as("the speaker ends with the newer command's volume").isEqualTo(10);
            assertThat(rig.sonos.calls()).contains("setVolume(1,40)", "setVolume(2,10)")
                .doesNotContain("setVolume(2,40)");
            assertThat(rig.checks.violations()).isEmpty();
        }
    }

    @Test
    void aNewerSetVolumeThatReachesAMemberWhileTheOlderGroupVolumeIsWritingItWaitsAndThenWins() throws Exception {
        try (SonosRig rig = rig()) {
            AtomicReference<CommandId> newer = new AtomicReference<>();
            onFirst(rig, "setVolume(2,40)", () -> {
                regroup(rig, TWO, THREE);
                newer.set(rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT));
                Eventually.await("the newer set-volume to wait for W of player 2 or to end",
                    () -> rig.locks.probe().volumeWriteQueueLength(TWO) == 1 || rig.outcomeOf(newer.get()) != null);
            });
            CommandId older = rig.commands.groupVolume("room_1", Bodies.value(40), SonosRig.CLIENT);

            assertThat(rig.await(older).outcome()).isEqualTo(new Outcome.Succeeded(false, null));

            assertThat(awaitFinal(rig, newer.get())).isEqualTo(new Outcome.Succeeded(false, new VolumeValue(10)));
            assertThat(rig.sonos.calls()).containsSubsequence("setVolume(2,40)", "setVolume(2,10)");
            assertThat(rig.sonos.volumeNow(2)).isEqualTo(10);
            assertThat(rig.checks.violations()).isEmpty();
        }
    }

    /**
     * A lock-level proof, not a schedule that can happen as staged: a set-volume and a step on one room share that
     * room's queue and so run one after the other. The newer set-volume stands in for a group volume that has passed
     * the {@code OlderCommands} running-wait timeout, and so reaches the room while the older step is still running.
     */
    @Test
    void aNewerWriteOfARegroupedRoomThatReachesItDuringAnOlderStepsReadWaitsForTheStepsWriteAndWins()
        throws Exception {
        // No workers: the test runs both commands itself, under the ids the queues gave them.
        try (SonosRig rig = prepared(SonosRig.planning(1, 2, 3))) {
            int before = rig.sonos.volumeNow(2);
            CommandId stepId = rig.commands.volumeStep("room_2", Direction.UP, SonosRig.CLIENT);
            CommandId newerId = rig.commands.setVolume("room_3", Bodies.value(10), SonosRig.CLIENT);
            AtomicReference<Outcome> newerOutcome = new AtomicReference<>();
            AtomicReference<Thread> newerThread = new AtomicReference<>();
            // Inside the step's read of player 2, which it makes under T for reading, V of player 1 and W of
            // player 2, player 2 is moved to player 3's group and the newer set-volume for it is started.
            Thread stepThread = Thread.currentThread();
            AtomicBoolean done = new AtomicBoolean();
            rig.sonos.onCall(call -> {
                if (call.equals("volume(2)") && Thread.currentThread() == stepThread && done.compareAndSet(false,
                    true)) {
                    regroup(rig, TWO, THREE);
                    newerThread.set(Thread.ofVirtual().start(() -> newerOutcome.set(run(rig, newerId,
                        new SetVolumeSpec(10, 60)))));
                    Eventually.await("the newer set-volume to wait for W of player 2 or to end",
                        () -> rig.locks.probe().volumeWriteQueueLength(TWO) == 1 || !newerThread.get().isAlive());
                }
            });

            Outcome stepOutcome = run(rig, stepId, new VolumeStepSpec(Direction.UP, 1, 5, 60));
            Bounded.join(newerThread.get());

            assertThat(stepOutcome).isEqualTo(new Outcome.Succeeded(false, new VolumeValue(before + 5)));
            assertThat(newerOutcome.get()).isEqualTo(new Outcome.Succeeded(false, new VolumeValue(10)));
            assertThat(rig.sonos.calls().stream().filter(call -> call.startsWith("setVolume(2")).toList())
                .as("the older step wrote first").containsExactly("setVolume(2," + (before + 5) + ")",
                    "setVolume(2,10)");
            assertThat(rig.sonos.volumeNow(2)).isEqualTo(10);
            assertThat(rig.checks.violations()).isEmpty();
        }
    }

    private static Outcome run(SonosRig rig, CommandId id, SonosSpec spec) {
        try {
            QueuedCommand command = new QueuedCommand(spec, id, rig.room(2), rig.clock.instant(), SonosRig.CLIENT);
            return rig.checks.execute(command, ExecutionContext.of(null, null, rig.room(2), rig.clock,
                rig.time.ticker(), Duration.ofSeconds(30), rig.queues.ledger()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @Test
    void aSetVolumeThatTookTheLockOfAGroupThePlayerLeftStillWritesOnceAndEndsSucceeded() throws Exception {
        try (SonosRig rig = rig()) {
            Duration patience = Duration.ofSeconds(60);
            CommandId set = rig.locks.underTopologyRead(rig.time.after(patience),
                () -> rig.locks.underVolume(ONE, rig.time.after(patience), () -> {
                    CommandId queued = rig.commands.setVolume("room_2", Bodies.value(25), SonosRig.CLIENT);
                    Eventually.await("the set-volume to wait for the volume lock of player 1",
                        () -> rig.locks.probe().volumeQueueLength(ONE) == 1);
                    regroup(rig, TWO, THREE);
                    return queued;
                }));

            assertThat(rig.await(set).outcome()).isEqualTo(new Outcome.Succeeded(false, new VolumeValue(25)));
            assertThat(rig.sonos.calls()).containsOnlyOnce("setVolume(2,25)");
            assertThat(rig.sonos.volumeNow(2)).isEqualTo(25);
            assertThat(rig.locks.holdsNothing()).isTrue();
            assertThat(rig.checks.violations()).isEmpty();
        }
    }

    @Test
    void aGroupVolumeWhoseGroupChangedItsCoordinatorWhileItWaitedForTEndsGroupChangedAndWritesNothing()
        throws Exception {
        try (SonosRig rig = rig()) {
            Duration patience = Duration.ofSeconds(60);
            // The group volume plans for {1, 2} coordinated by 1 and queues for T for reading behind this write hold.
            // The same two players are then coordinated by 2: the members are the same, the coordinator is not.
            CommandId group = rig.locks.underTopologyWrite(rig.time.after(patience), () -> {
                CommandId queued = rig.commands.groupVolume("room_1", Bodies.value(40), SonosRig.CLIENT);
                Eventually.await("the group volume to wait for T", () -> rig.locks.probe().topologyQueueLength() == 1);
                rig.sonos.publish(Topologies.groups(3, new int[] {2, 1}, new int[] {3}));
                return queued;
            });

            var problem = problem(rig.await(group).outcome());

            assertThat(problem.extensions()).containsEntry("reason", "group-changed");
            assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("setVolume"));
            assertThat(rig.locks.holdsNothing()).isTrue();
        }
    }

    @Test
    void aGroupVolumeWhoseMembersAreTheSameAndWhoseCoordinatorIsTheSameStillWrites() throws Exception {
        try (SonosRig rig = rig()) {
            Duration patience = Duration.ofSeconds(60);
            CommandId group = rig.locks.underTopologyWrite(rig.time.after(patience), () -> {
                CommandId queued = rig.commands.groupVolume("room_1", Bodies.value(40), SonosRig.CLIENT);
                Eventually.await("the group volume to wait for T", () -> rig.locks.probe().topologyQueueLength() == 1);
                rig.sonos.publish(Topologies.groups(3, new int[] {1, 2}, new int[] {3}));
                return queued;
            });

            assertThat(rig.await(group).outcome()).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.calls()).contains("setVolume(1,40)", "setVolume(2,40)");
        }
    }
}
