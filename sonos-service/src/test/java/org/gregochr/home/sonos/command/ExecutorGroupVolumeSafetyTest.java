package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.CheckedExecutor;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/**
 * Group volume against the commands it races with: an older set-volume a worker already took, a group whose
 * coordinator could not be accepted, and a member that has no catalogue key.
 */
class ExecutorGroupVolumeSafetyTest {

    private static final Outcome.Succeeded DONE = new Outcome.Succeeded(false, null);

    /** Players 1 to 3 in one group; players 2 and 3 are both called Study, so neither has a key. */
    private static Topology withUnkeyedMembers() {
        Topology flat = Topologies.grouped(2, 1, 2, 3);
        List<Player> players = flat.players().stream().map(player -> FakeSonos.number(player.id()) == 1 ? player
            : new Player(player.id(), "Study", player.address(), player.bootSeq())).toList();
        return new Topology(players, flat.groups(), flat.nonRooms(), flat.vanished(), 2);
    }

    /** The same group with a coordinator whose address was rejected. */
    private static Topology withNoCoordinator() {
        Topology flat = Topologies.grouped(2, 1, 2, 3);
        return new Topology(flat.players(), List.of(new Group(null, flat.groups().get(0).members())),
            flat.nonRooms(), flat.vanished(), 2);
    }

    @Test
    void aSetVolumeThatAWorkerAlreadyTookFinishesBeforeTheGroupWritesAndTheGroupValueWins() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(2).path());
            CommandId older = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            parked.awaitEntered();
            int waiting = rig.scheduler.pendingTasks();

            CommandId group = rig.commands.groupVolume("room_1", Bodies.value(40), SonosRig.CLIENT);
            Eventually.await("the group volume to wait for the older command",
                () -> rig.scheduler.pendingTasks() > waiting);
            assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("setVolume"));
            parked.release();

            assertThat(rig.await(group).outcome()).isEqualTo(DONE);
            assertThat(rig.await(older).outcome()).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.sonos.calls()).containsSubsequence("setVolume(2,10)", "setVolume(2,40)");
            assertThat(rig.sonos.volumeNow(2)).isEqualTo(40);
            assertThat(rig.checks.violations()).isEmpty();
        }
    }

    @Test
    void aTopologyWriterQueuedBehindAReaderDoesNotStallTheGroupOrTheOlderCommand() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            Instant start = rig.clock.instant();
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(2).path());
            CommandId older = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            parked.awaitEntered();
            Thread writer = Thread.ofVirtual().unstarted(() -> {
                try {
                    rig.locks.underTopologyWrite(rig.time.after(Duration.ofSeconds(60)), () -> {
                        assertThat(rig.locks.holdsNothing()).isFalse();
                        return null;
                    });
                } catch (HouseholdLocks.LockWaitException | InterruptedException e) {
                    throw new AssertionError(e);
                }
            });
            CommandId group = rig.locks.underTopologyRead(rig.time.after(Duration.ofSeconds(60)), () -> {
                writer.start();
                Eventually.await("the writer to queue for T", () -> rig.locks.probe().topologyQueueLength() == 1);
                int waiting = rig.scheduler.pendingTasks();

                CommandId queued = rig.commands.groupVolume("room_1", Bodies.value(40), SonosRig.CLIENT);
                Eventually.await("the group volume to wait for the older command, holding no lock",
                    () -> rig.scheduler.pendingTasks() > waiting);
                parked.release();
                Eventually.await("the older command to queue behind the writer",
                    () -> rig.locks.probe().topologyQueueLength() == 2);
                return queued;
            });

            assertThat(rig.await(group).outcome()).isEqualTo(DONE);
            Bounded.join(writer);
            assertThat(rig.await(older).outcome()).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.sonos.calls()).containsSubsequence("setVolume(2,10)", "setVolume(2,40)");
            assertThat(rig.sonos.volumeNow(2)).isEqualTo(40);
            assertThat(rig.clock.instant()).as("nothing waited out the running wait").isEqualTo(start);
            assertThat(rig.checks.violations()).isEmpty();
        }
    }

    @Test
    void aGroupRegroupedWhileTheCommandWaitedIsAConflictAndNothingIsWritten() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(2).path());
            CommandId older = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            parked.awaitEntered();
            int waiting = rig.scheduler.pendingTasks();
            CommandId group = rig.commands.groupVolume("room_1", Bodies.value(40), SonosRig.CLIENT);
            Eventually.await("the group volume to wait for the older command",
                () -> rig.scheduler.pendingTasks() > waiting);

            rig.sonos.publish(Topologies.of(2, 1, 2));
            parked.release();

            var problem = problem(rig.await(group).outcome());
            assertThat(problem.type()).isEqualTo(ProblemType.CONFLICT);
            assertThat(problem.extensions()).containsEntry("reason", "group-changed");
            rig.await(older);
            assertThat(rig.sonos.calls()).doesNotContain("setVolume(1,40)", "setVolume(2,40)");
        }
    }

    @Test
    void aRoomLeftOutOfTheTopologyWhileTheCommandWaitedIsGone() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(2).path());
            CommandId older = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            parked.awaitEntered();
            int waiting = rig.scheduler.pendingTasks();
            CommandId group = rig.commands.groupVolume("room_1", Bodies.value(40), SonosRig.CLIENT);
            Eventually.await("the group volume to wait for the older command",
                () -> rig.scheduler.pendingTasks() > waiting);

            rig.sonos.publish(Topologies.of(2, 2));
            parked.release();

            assertThat(problem(rig.await(group).outcome()).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            rig.await(older);
        }
    }

    @Test
    void anOlderCommandStillRunningAtTheDeadlineIsLoggedAndTheGroupGoesOn() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2); LogCapture log = new LogCapture()) {
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(2).path());
            CommandId older = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            parked.awaitEntered();
            int waiting = rig.scheduler.pendingTasks();

            CommandId group = rig.commands.groupVolume("room_1", Bodies.value(40), SonosRig.CLIENT);
            Eventually.await("the group volume to wait for the older command",
                () -> rig.scheduler.pendingTasks() > waiting);
            rig.scheduler.advance(OlderCommands.RUNNING_WAIT);

            assertThat(rig.await(group).outcome()).isEqualTo(DONE);
            assertThat(rig.sonos.calls()).contains("setVolume(2,40)").doesNotContain("setVolume(2,10)");
            assertThat(log.messages()).anyMatch(message -> message.contains("was still running"));
            parked.release();
            rig.await(older);
        }
    }

    @Test
    void aGroupWithNoCoordinatorIsOfflineAndNothingIsSweptOrWritten() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2, 3)) {
            Gate gate = rig.sonos.hold(Step.PLAY, 1);
            rig.commands.transport("room_2", Action.PLAY, SonosRig.CLIENT);
            gate.awaitEntered();
            CommandId queued = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            rig.sonos.publish(withNoCoordinator());

            var problem = problem(rig.groupVolume(1, 40));
            gate.release();

            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
            assertThat(problem.extensions()).containsEntry("reason", "no-coordinator");
            assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("setVolume"));
            assertThat(rig.await(queued).outcome()).isNotInstanceOf(Outcome.Superseded.class);
        }
    }

    @Test
    void aSetVolumeInAGroupWithNoCoordinatorIsOffline() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.publish(withNoCoordinator());

            var problem = problem(rig.run(2, new SetVolumeSpec(30, 60)));

            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
            assertThat(problem.extensions()).containsEntry("reason", "no-coordinator");
            assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("setVolume"));
        }
    }

    @Test
    void aVolumeStepInAGroupWithNoCoordinatorIsOffline() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.publish(withNoCoordinator());

            var problem = problem(rig.run(2, new VolumeStepSpec(VolumeStepSpec.Direction.UP, 1, 3, 60)));

            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
            assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("setVolume")
                || call.startsWith("volume"));
        }
    }

    @Test
    void aTransportCommandInAGroupWithNoCoordinatorIsOffline() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.publish(withNoCoordinator());

            var problem = problem(rig.run(2, new TransportSpec(Action.PLAY)));

            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
            assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("play"));
        }
    }

    @Test
    void aMemberWithNoKeyIsStillWrittenUnderTheGlobalCap() throws Exception {
        try (SonosRig rig = SonosRig.grouped(TestSettings.volumes(3, 50, Map.of("room_1", 30)), 1, 2, 3)) {
            rig.sonos.publish(withUnkeyedMembers());
            assertThat(rig.states.catalogue().roomOf(FakeIds.player(2))).isEmpty();

            Outcome outcome = rig.groupVolume(1, 100);

            assertThat(outcome).isEqualTo(DONE);
            assertThat(rig.sonos.calls().subList(0, 1)).containsExactly("setVolume(1,30)");
            assertThat(rig.sonos.calls()).contains("setVolume(2,50)", "setVolume(3,50)");
            assertThat(rig.sonos.calls()).contains("refresh(2,RENDERING_CONTROL)", "refresh(3,RENDERING_CONTROL)");
        }
    }

    @Test
    void aMemberWithNoKeyIsNamedByItsHashedIdAndNeverByItsName() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2, 3); LogCapture log = new LogCapture()) {
            rig.sonos.publish(withUnkeyedMembers());
            rig.sonos.report(2, Bodies.fixed(true));
            rig.sonos.failNext(Step.SET_VOLUME, 3, new CallResult.ApiDisabled<>(Step.SET_VOLUME));

            var problem = problem(rig.groupVolume(1, 40));

            assertThat(problem.extensions()).containsEntry("failedStep", "volume/" + FakeIds.player(3).hashed());
            assertThat(log.messages()).anyMatch(message -> message.contains("room=" + FakeIds.player(2).hashed()));
            assertThat(log.everything()).noneMatch(line -> line.contains("Study"));
            assertThat(rig.sonos.calls()).doesNotContain("setVolume(2,40)");
        }
    }
}
