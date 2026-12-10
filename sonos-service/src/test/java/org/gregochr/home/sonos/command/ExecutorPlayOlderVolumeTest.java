package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.command.VolumeStepSpec.Direction;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.CheckedExecutor;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/**
 * A play that sets volumes against the older set-volume commands it races with (a command a worker already took, which
 * may reach a speaker after the play's volume step), and the members of its group that have no catalogue key.
 */
class ExecutorPlayOlderVolumeTest {

    private static final Outcome.Succeeded DONE = new Outcome.Succeeded(false, null);

    private static FavouriteSpec favourite(List<String> members, Integer volume) {
        return new FavouriteSpec("fav_a", "FV:2/1", members, volume);
    }

    /** Players 1 to 3 in one group; players 2 and 3 are both called Study, so neither has a key. */
    private static Topology withUnkeyedMembers() {
        Topology flat = Topologies.grouped(2, 1, 2, 3);
        List<Player> players = flat.players().stream().map(player -> FakeSonos.number(player.id()) == 1 ? player
            : new Player(player.id(), "Study", player.address(), player.bootSeq())).toList();
        return new Topology(players, flat.groups(), flat.nonRooms(), flat.vanished(), 2);
    }

    @Test
    void aSetVolumeThatAWorkerAlreadyTookFinishesBeforeThePlaysVolumeAndThePlaysValueWins() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(2).path());
            CommandId older = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            parked.awaitEntered();
            int waiting = rig.scheduler.pendingTasks();

            CommandId play = rig.queues.enqueue(rig.room(1), favourite(null, 30), SonosRig.CLIENT);
            Eventually.await("the play to wait for the older command",
                () -> rig.scheduler.pendingTasks() > waiting);
            assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("setVolume"));
            parked.release();

            assertThat(rig.await(play).outcome()).isEqualTo(DONE);
            assertThat(rig.await(older).outcome()).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.sonos.calls()).containsSubsequence("setVolume(2,10)", "setVolume(2,30)");
            assertThat(rig.sonos.volumeNow(2)).isEqualTo(30);
            assertThat(rig.checks.violations()).isEmpty();
        }
    }

    @Test
    void aPlayThatNamesMembersWaitsForTheirOlderSetVolumesToo() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(2).path());
            CommandId older = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            parked.awaitEntered();
            int waiting = rig.scheduler.pendingTasks();

            CommandId play = rig.queues.enqueue(rig.room(1), favourite(List.of("room_2"), 30), SonosRig.CLIENT);
            Eventually.await("the play to wait for the older command",
                () -> rig.scheduler.pendingTasks() > waiting);
            parked.release();

            assertThat(rig.await(play).outcome()).isEqualTo(DONE);
            assertThat(rig.await(older).outcome()).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.sonos.calls()).containsSubsequence("setVolume(2,10)", "setVolume(2,30)");
            assertThat(rig.sonos.volumeNow(2)).isEqualTo(30);
        }
    }

    @Test
    void aPlayWithNoVolumeDoesNotWaitForAnOlderSetVolume() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(2).path());
            CommandId older = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            parked.awaitEntered();

            CommandId play = rig.queues.enqueue(rig.room(1), favourite(null, null), SonosRig.CLIENT);

            assertThat(rig.await(play).outcome()).isEqualTo(DONE);
            parked.release();
            assertThat(rig.await(older).outcome()).isInstanceOf(Outcome.Succeeded.class);
        }
    }

    @Test
    void aGroupThatChangedDuringTheWaitIsAConflictAndNothingIsWritten() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(2).path());
            CommandId older = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            parked.awaitEntered();
            int waiting = rig.scheduler.pendingTasks();
            CommandId play = rig.queues.enqueue(rig.room(1), favourite(null, 30), SonosRig.CLIENT);
            Eventually.await("the play to wait for the older command",
                () -> rig.scheduler.pendingTasks() > waiting);

            rig.sonos.publish(Topologies.of(2, 1, 2));
            parked.release();

            var problem = problem(rig.await(play).outcome());
            assertThat(problem.type()).isEqualTo(ProblemType.CONFLICT);
            assertThat(problem.extensions()).containsEntry("reason", "group-changed");
            assertThat(rig.sonos.calls()).doesNotContain("setVolume(2,30)", "setVolume(1,30)");
            assertThat(rig.await(older).outcome()).isInstanceOf(Outcome.Succeeded.class);
        }
    }

    @Test
    void aMemberWithNoKeyIsWrittenByAPlayUnderTheGlobalCapAndNamedByItsHashedId() throws Exception {
        try (SonosRig rig = SonosRig.grouped(TestSettings.volumes(3, 50, Map.of("room_1", 30)), 1, 2, 3)) {
            rig.sonos.publish(withUnkeyedMembers());
            assertThat(rig.states.catalogue().roomOf(FakeIds.player(2))).isEmpty();

            Outcome outcome = rig.runQueued(1, favourite(null, 100));

            assertThat(outcome).isEqualTo(DONE);
            assertThat(rig.sonos.calls()).containsSubsequence("setVolume(1,30)", "playFavourite(1)");
            assertThat(rig.sonos.calls()).contains("setVolume(2,50)", "setVolume(3,50)");
            assertThat(rig.sonos.calls()).contains("playFavourite(1)");
        }
    }

    @Test
    void aFailedVolumeOfAMemberWithNoKeyNamesItByItsHashedIdOnly() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2, 3)) {
            rig.sonos.publish(withUnkeyedMembers());
            rig.sonos.failNext(Step.SET_VOLUME, 3, new CallResult.ApiDisabled<>(Step.SET_VOLUME));

            var problem = problem(rig.runQueued(1, favourite(null, 40)));

            assertThat(problem.extensions()).containsEntry("failedStep", "volume/" + FakeIds.player(3).hashed());
            assertThat(rig.sonos.calls()).doesNotContain("playFavourite(1)");
        }
    }

    @Test
    void aSetVolumeQueuedBeforeThePlayAndTakenByAWorkerDuringTheWaitEndsDroppedStaleAndThePlaysVolumeStays()
        throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked first = rig.checks.parkNextOn(rig.room(2).path());
            CommandId running = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            first.awaitEntered();
            CommandId queued = rig.commands.setVolume("room_2", Bodies.value(20), SonosRig.CLIENT);
            int waiting = rig.scheduler.pendingTasks();
            CommandId play = rig.queues.enqueue(rig.room(1), favourite(null, 30), SonosRig.CLIENT);
            Eventually.await("the play to wait for the older command", () -> rig.scheduler.pendingTasks() > waiting);
            CheckedExecutor.Parked second = rig.checks.parkNextOn(rig.room(2).path());
            // The play must not reach its per-room supersede before a worker has taken the queued command, or the
            // command would be superseded instead of dropped (the worker and the play race once the running command
            // ends). T read is held here, so the play, which needs T write, cannot get past the wait until the
            // queued command is parked as the running one, holding no lock. The running command needs T read too,
            // which is shared, and no writer can be queued yet: the play only queues for T after it has waited.
            rig.locks.underTopologyRead(rig.time.after(Duration.ofSeconds(60)), () -> {
                first.release();
                second.awaitEntered();
                return null;
            });

            assertThat(rig.await(play).outcome()).isEqualTo(DONE);
            second.release();

            assertThat(rig.await(running).outcome()).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.await(queued).outcome()).isEqualTo(new Outcome.DroppedStale());
            assertThat(rig.sonos.calls()).doesNotContain("setVolume(2,20)");
            assertThat(rig.sonos.volumeNow(2)).isEqualTo(30);
            assertThat(rig.checks.violations()).isEmpty();
        }
    }

    @Test
    void aSetVolumeAcceptedAfterThePlayStillAppliesAndEndsAsTheLastWord() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(2).path());
            CommandId running = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            parked.awaitEntered();
            int waiting = rig.scheduler.pendingTasks();
            CommandId play = rig.queues.enqueue(rig.room(1), favourite(null, 30), SonosRig.CLIENT);
            Eventually.await("the play to wait for the older command", () -> rig.scheduler.pendingTasks() > waiting);
            CommandId newer = rig.commands.setVolume("room_2", Bodies.value(20), SonosRig.CLIENT);
            parked.release();

            assertThat(rig.await(play).outcome()).isEqualTo(DONE);
            assertThat(rig.await(running).outcome()).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.await(newer).outcome()).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.sonos.volumeNow(2)).isEqualTo(20);
        }
    }

    @Test
    void aVolumeStepOlderThanAWriteOfTheRoomEndsDroppedStale() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(2).path());
            CommandId running = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            parked.awaitEntered();
            CommandId step = rig.commands.volumeStep("room_2", Direction.UP, SonosRig.CLIENT);
            CommandId newer = rig.commands.transport("room_1", Action.PAUSE, SonosRig.CLIENT);
            rig.queues.recordApplied(rig.room(2), SonosKinds.VOLUME, newer);
            parked.release();

            assertThat(rig.await(running).outcome()).isEqualTo(new Outcome.DroppedStale());
            assertThat(rig.await(step).outcome()).isEqualTo(new Outcome.DroppedStale());
            assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("setVolume"));
            assertThat(rig.await(newer).phase()).isEqualTo(CommandStatus.Phase.FINAL);
        }
    }

    @Test
    void aGroupVolumeSkipsARoomThatANewerCommandAlreadyWroteAndWritesTheRest() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(2).path());
            CommandId running = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            parked.awaitEntered();
            int waiting = rig.scheduler.pendingTasks();
            CommandId group = rig.commands.groupVolume("room_1", Bodies.value(40), SonosRig.CLIENT);
            Eventually.await("the group volume to wait for the older command",
                () -> rig.scheduler.pendingTasks() > waiting);
            CommandId newer = rig.commands.transport("room_1", Action.PAUSE, SonosRig.CLIENT);
            rig.queues.recordApplied(rig.room(2), SonosKinds.VOLUME, newer);
            parked.release();

            assertThat(rig.await(group).outcome()).isEqualTo(DONE);
            assertThat(rig.await(running).outcome()).isEqualTo(new Outcome.DroppedStale());
            assertThat(rig.sonos.calls()).contains("setVolume(1,40)").doesNotContain("setVolume(2,40)");
        }
    }

    @Test
    void aGroupVolumeWhoseEveryRoomWasWrittenByANewerCommandEndsDroppedStale() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(2).path());
            CommandId running = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            parked.awaitEntered();
            int waiting = rig.scheduler.pendingTasks();
            CommandId group = rig.commands.groupVolume("room_1", Bodies.value(40), SonosRig.CLIENT);
            Eventually.await("the group volume to wait for the older command",
                () -> rig.scheduler.pendingTasks() > waiting);
            CommandId newer = rig.commands.transport("room_1", Action.PAUSE, SonosRig.CLIENT);
            rig.queues.recordApplied(rig.room(1), SonosKinds.VOLUME, newer);
            rig.queues.recordApplied(rig.room(2), SonosKinds.VOLUME, newer);
            parked.release();

            assertThat(rig.await(group).outcome()).isEqualTo(new Outcome.DroppedStale());
            assertThat(rig.await(running).outcome()).isEqualTo(new Outcome.DroppedStale());
            assertThat(rig.sonos.calls()).doesNotContain("setVolume(1,40)", "setVolume(2,40)");
        }
    }

    @Test
    void aPlaySkipsTheVolumeOfARoomThatANewerCommandAlreadyWroteButStillPlays() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(1).path());
            CommandId older = rig.queues.enqueue(rig.room(1), favourite(null, 30), SonosRig.CLIENT);
            parked.awaitEntered();
            CommandId newer = rig.commands.transport("room_2", Action.PAUSE, SonosRig.CLIENT);
            rig.queues.recordApplied(rig.room(2), SonosKinds.VOLUME, newer);
            parked.release();

            assertThat(rig.await(older).outcome()).isEqualTo(DONE);
            assertThat(rig.sonos.calls()).contains("setVolume(1,30)", "playFavourite(1)")
                .doesNotContain("setVolume(2,30)");
        }
    }
}
