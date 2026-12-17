package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.applied;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.command.VolumeStepSpec.Direction;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.room.VolumeValue;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/**
 * The commands against each other, through the platform's real queues and the real locks, with calls held on gates.
 * Nothing here sleeps or advances time to end a wait: a test waits until a thread is parked, then acts.
 */
class LockDisciplineTest {

    /** Fewer than the platform keeps outcomes for, so none is forgotten before it is read. */
    private static final int BATCH = 200;

    private static List<String> volumeWrites(SonosRig rig) {
        return rig.sonos.calls().stream().filter(call -> call.startsWith("setVolume")).toList();
    }

    @Test
    void twoGroupVolumesOnOneGroupRunOneAfterTheOtherAndEndAtTheLaterValue() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            Gate gate = rig.sonos.hold(Step.SET_VOLUME, 1);
            CommandId first = rig.commands.groupVolume("room_1", Bodies.value(30), SonosRig.CLIENT);
            gate.awaitEntered();
            CommandId second = rig.commands.groupVolume("room_2", Bodies.value(50), SonosRig.CLIENT);
            Eventually.await("the second group volume to wait for V", () -> rig.locks.probe().volumeQueueLength(
                FakeIds.player(1)) == 1);

            gate.release();
            rig.await(first);
            rig.await(second);

            assertThat(volumeWrites(rig)).containsExactly("setVolume(1,30)", "setVolume(2,30)", "setVolume(1,50)",
                "setVolume(2,50)");
            assertThat(rig.sonos.volumeNow(1)).isEqualTo(50);
            assertThat(rig.sonos.volumeNow(2)).isEqualTo(50);
        }
    }

    @Test
    void aRoomLocalSetDuringAGroupVolumeLandsAfterTheWholeSequence() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            Gate gate = rig.sonos.hold(Step.SET_VOLUME, 1);
            CommandId group = rig.commands.groupVolume("room_1", Bodies.value(30), SonosRig.CLIENT);
            gate.awaitEntered();
            CommandId local = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            Eventually.await("the set to wait for V",
                () -> rig.locks.probe().volumeQueueLength(FakeIds.player(1)) == 1);

            gate.release();
            rig.await(group);
            rig.await(local);

            assertThat(volumeWrites(rig)).containsExactly("setVolume(1,30)", "setVolume(2,30)", "setVolume(2,10)");
            assertThat(rig.sonos.volumeNow(2)).isEqualTo(10);
        }
    }

    @Test
    void twoTransportCommandsOnOneGroupTakeTurns() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            Gate gate = rig.sonos.hold(Step.PLAY, 1);
            CommandId first = rig.commands.transport("room_1", Action.PLAY, SonosRig.CLIENT);
            gate.awaitEntered();
            CommandId second = rig.commands.transport("room_2", Action.PAUSE, SonosRig.CLIENT);
            Eventually.await("the second command to wait for C", () -> rig.locks.probe().coordinatorQueueLength(
                FakeIds.player(1)) == 1);
            assertThat(rig.sonos.calls()).containsExactly("play(1)");

            gate.release();
            rig.await(first);
            rig.await(second);

            assertThat(rig.sonos.calls()).containsExactly("play(1)", "pause(1)");
        }
    }

    @Test
    void aVolumeNudgeDoesNotWaitForATransportCommand() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            Gate gate = rig.sonos.hold(Step.PLAY, 1);
            CommandId play = rig.commands.transport("room_1", Action.PLAY, SonosRig.CLIENT);
            gate.awaitEntered();

            CommandId nudge = rig.commands.volumeStep("room_2", Direction.UP, SonosRig.CLIENT);
            CommandStatus done = rig.await(nudge);

            assertThat(done.outcome()).isEqualTo(new Outcome.Succeeded(false, new VolumeValue(23)));
            assertThat(rig.sonos.calls()).contains("setVolume(2,23)");
            gate.release();
            rig.await(play);
        }
    }

    @Test
    void aRelativeCommandGivesUpAtItsSmallBudgetWhileASetVolumeKeepsWaitingForV() throws Exception {
        try (SonosRig rig = SonosRig.grouped(Duration.ofMillis(20), 1, 2)) {
            Gate gate = rig.sonos.hold(Step.SET_VOLUME, 1);
            CommandId group = rig.commands.groupVolume("room_1", Bodies.value(30), SonosRig.CLIENT);
            gate.awaitEntered();
            AtomicReference<Outcome> setResult = new AtomicReference<>();
            Thread setter = Thread.ofVirtual().start(() -> {
                try {
                    setResult.set(rig.run(2, new SetVolumeSpec(35, 60)));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            Eventually.await("the set to wait for V",
                () -> rig.locks.probe().volumeQueueLength(FakeIds.player(1)) == 1);

            Outcome step = rig.run(2, new VolumeStepSpec(Direction.UP, 1, 3, 60));

            assertThat(problem(step).extensions()).containsEntry("reason", "lock-wait");
            assertThat(setResult.get()).isNull();
            assertThat(rig.locks.probe().volumeQueueLength(FakeIds.player(1))).isEqualTo(1);
            gate.release();
            Bounded.join(setter);
            rig.await(group);
            assertThat(applied(setResult.get())).isEqualTo(new VolumeValue(35));
        }
    }

    @Test
    void aGroupVolumeSupersedesAQueuedSetThatIsBehindAHeldOne() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            Gate gate = rig.sonos.hold(Step.SET_VOLUME, 2);
            CommandId held = rig.commands.setVolume("room_2", Bodies.value(15), SonosRig.CLIENT);
            gate.awaitEntered();
            CommandId behind = rig.commands.setVolume("room_2", Bodies.value(16), SonosRig.CLIENT);
            int waiting = rig.scheduler.pendingTasks();
            CommandId group = rig.commands.groupVolume("room_1", Bodies.value(40), SonosRig.CLIENT);
            Eventually.await("the group volume to wait for the running set",
                () -> rig.scheduler.pendingTasks() > waiting);

            gate.release();
            rig.await(held);
            rig.await(group);

            assertThat(rig.queues.outcomes().find(behind).orElseThrow().outcome())
                .isInstanceOf(Outcome.Superseded.class);
            assertThat(rig.sonos.calls()).doesNotContain("setVolume(2,16)");
        }
    }

    @Test
    void aRetryAfterARefusalStillWaitsOnTheCommandDeadlineWhenTheBudgetHasPassed() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800,
                Step.PLAY));
            for (int i = 0; i < 3; i++) {
                rig.sonos.readsAnswer(new CallResult.Ok<>(Topologies.grouped(2, 2, 1)));
            }
            rig.sonos.onCall(call -> {
                if (call.equals("play(1)")) {
                    rig.clock.advance(Duration.ofSeconds(10));
                }
            });
            CountDownLatch held = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Thread holder = Thread.ofVirtual().start(() -> {
                try {
                    rig.locks.underCoordinator(FakeIds.player(2), rig.time.after(Duration.ofSeconds(60)), () -> {
                        held.countDown();
                        release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
                        return null;
                    });
                } catch (HouseholdLocks.LockWaitException | InterruptedException e) {
                    throw new AssertionError(e);
                }
            });
            assertThat(held.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
            CompletableFuture<Outcome> run = new CompletableFuture<>();
            Thread worker = Thread.ofVirtual().start(() -> {
                try {
                    run.complete(rig.run(2, new TransportSpec(Action.PLAY)));
                } catch (InterruptedException | RuntimeException e) {
                    run.completeExceptionally(e);
                }
            });
            Eventually.await("the retry to wait for C of the new coordinator", () -> rig.locks.probe()
                .coordinatorHasQueuedThread(FakeIds.player(2), worker));

            release.countDown();

            assertThat(run.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isEqualTo(new Outcome.Succeeded(false,
                null));
            assertThat(rig.sonos.calls()).containsExactly("play(1)", "readTopology(2)",
                "readTopology(2)", "readTopology(2)", "play(2)");
            Bounded.join(holder);
        }
    }

    @Test
    void aSeededStressLeavesEveryCommandFinalAndNoRuleBroken() throws Exception {
        try (SonosRig rig = SonosRig.empty()) {
            rig.sonos.publish(twoGroupsAt(1));
            Random random = new Random(20261207L);
            List<CommandId> ids = new ArrayList<>();
            Thread churn = Thread.ofVirtual().start(() -> {
                for (int seq = 2; seq < 60; seq++) {
                    rig.sonos.publish(seq % 2 == 0 ? twoGroupsAt(seq) : otherGroupsAt(seq));
                }
            });
            int finished = 0;
            for (int i = 0; i < 2000; i++) {
                String room = "room_" + (1 + random.nextInt(4));
                try {
                    ids.add(enqueueRandom(rig, room, random));
                } catch (CommandRejectedException e) {
                    assertThat(e.problem().type()).isIn(ProblemType.QUEUE_FULL, ProblemType.CONFLICT);
                }
                if (ids.size() == BATCH) {
                    finished += settle(rig, ids);
                }
            }
            finished += settle(rig, ids);
            Bounded.join(churn);

            assertThat(finished).isPositive();
            assertThat(rig.checks.violations()).as("commands that ended on a worker still holding a lock").isEmpty();
            assertThat(rig.locks.holdsNothing()).isTrue();
        }
    }

    private static int settle(SonosRig rig, List<CommandId> ids) throws Exception {
        int done = 0;
        for (CommandId id : ids) {
            CommandStatus status = rig.await(id);
            assertThat(status.outcome()).isNotNull();
            if (status.outcome() instanceof Outcome.Failed failed) {
                assertThat(failed.problem().type()).isNotEqualTo(ProblemType.INTERNAL);
            }
            done++;
        }
        ids.clear();
        return done;
    }

    private static Topology twoGroupsAt(long seq) {
        return join(Topologies.grouped(seq, 1, 2), Topologies.grouped(seq, 3, 4), seq);
    }

    private static Topology otherGroupsAt(long seq) {
        return join(Topologies.grouped(seq, 1, 3), Topologies.grouped(seq, 2, 4), seq);
    }

    private static Topology join(Topology first, Topology second, long seq) {
        List<Player> players = new ArrayList<>(first.players());
        second.players().stream().filter(player -> players.stream().noneMatch(known -> known.id().equals(
            player.id()))).forEach(players::add);
        List<Group> groups = new ArrayList<>(first.groups());
        groups.addAll(second.groups());
        return new Topology(players, groups, List.of(), List.of(), seq);
    }

    private static CommandId enqueueRandom(SonosRig rig, String room, Random random) {
        return switch (random.nextInt(9)) {
            case 0 -> rig.commands.transport(room, Action.PLAY, SonosRig.CLIENT);
            case 1 -> rig.commands.transport(room, Action.PAUSE, SonosRig.CLIENT);
            case 2 -> rig.commands.transport(room, Action.PLAYPAUSE, SonosRig.CLIENT);
            case 3 -> rig.commands.transport(room, Action.NEXT, SonosRig.CLIENT);
            case 4 -> rig.commands.volumeStep(room, Direction.UP, SonosRig.CLIENT);
            case 5 -> rig.commands.volumeStep(room, Direction.DOWN, SonosRig.CLIENT);
            case 6 -> rig.commands.setVolume(room, Bodies.value(random.nextInt(101)), SonosRig.CLIENT);
            default -> rig.commands.groupVolume(room, Bodies.value(random.nextInt(101)), SonosRig.CLIENT);
        };
    }
}
