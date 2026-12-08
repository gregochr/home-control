package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.CheckedExecutor;
import org.gregochr.home.sonos.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.SonosRig;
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

            rig.publish(Topologies.of(2, 1, 2));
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
            rig.publish(withUnkeyedMembers());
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
            rig.publish(withUnkeyedMembers());
            rig.sonos.failNext(Step.SET_VOLUME, 3, new CallResult.ApiDisabled<>(Step.SET_VOLUME));

            var problem = problem(rig.runQueued(1, favourite(null, 40)));

            assertThat(problem.extensions()).containsEntry("failedStep", "volume/" + FakeIds.player(3).hashed());
            assertThat(rig.sonos.calls()).doesNotContain("playFavourite(1)");
        }
    }
}
