package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.command.VolumeStepSpec.Direction;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/**
 * The topology write commands against the other commands, through the platform's real queues and the real locks,
 * with calls held on gates. Nothing here sleeps: a test waits until a thread is parked on a lock, then acts.
 */
class WriteLockDisciplineTest {

    private static final int BATCH = 200;
    private static final String STREAM_URL = "http://h.example.com/a";

    private static FavouriteSpec favourite(List<String> members, Integer volume) {
        return new FavouriteSpec("fav_a", "FV:2/1", members, volume);
    }

    private static FavouriteSpec otherFavourite(List<String> members, Integer volume) {
        return new FavouriteSpec("fav_b", "FV:2/2", members, volume);
    }

    private static List<String> favouritesPlayed(SonosRig rig) {
        return rig.sonos.favouriteIds();
    }

    private static List<String> volumeWrites(SonosRig rig) {
        return rig.sonos.calls().stream().filter(call -> call.startsWith("setVolume")).toList();
    }

    private static CommandId play(SonosRig rig, int room, FavouriteSpec spec) {
        return rig.queues.enqueue(rig.room(room), spec, SonosRig.CLIENT);
    }

    @Test
    void aGroupWaitsForAnInFlightPlayAndANudgeThatArrivesAfterItWaitsForTheGroup() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2, 3)) {
            FakeSonos.Gate gate = rig.sonos.hold(Step.PLAY, 1);
            CommandId playing = rig.commands.transport("room_1", Action.PLAY, SonosRig.CLIENT);
            gate.awaitEntered();
            CommandId group = rig.commands.group("room_2", Bodies.json("{\"to\":\"room_1\"}"), SonosRig.CLIENT);
            Eventually.await("the group to wait for T write", () -> rig.locks.probe().topologyQueueLength() == 1);
            CommandId nudge = rig.commands.volumeStep("room_3", Direction.UP, SonosRig.CLIENT);
            Eventually.await("the nudge to wait behind the group", () -> rig.locks.probe().topologyQueueLength() == 2);
            assertThat(rig.sonos.calls()).containsExactly("play(1)");

            gate.release();
            rig.await(playing);
            rig.await(group);
            rig.await(nudge);

            List<String> calls = rig.sonos.calls();
            assertThat(calls.indexOf("play(1)")).isLessThan(calls.indexOf("join(2,1)"));
            assertThat(calls.indexOf("join(2,1)")).isLessThan(calls.indexOf("setVolume(3,23)"));
        }
    }

    @Test
    void aPlayWithAVolumeLetsNoGroupVolumeLandAmongItsOwnWrites() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            FakeSonos.Gate gate = rig.sonos.hold(Step.SET_VOLUME, 1);
            CommandId playing = play(rig, 1, favourite(null, 30));
            gate.awaitEntered();
            CommandId groupVolume = rig.commands.groupVolume("room_2", Bodies.value(50), SonosRig.CLIENT);
            Eventually.await("the group volume to wait for T", () -> rig.locks.probe().topologyQueueLength() == 1);

            gate.release();
            rig.await(playing);
            rig.await(groupVolume);

            assertThat(volumeWrites(rig)).containsExactly("setVolume(1,30)", "setVolume(2,30)", "setVolume(1,50)",
                "setVolume(2,50)");
        }
    }

    @Test
    void anotherRoomsPlayParkedForTReadGetsItAtTheDowngradeThenParksOnCAndPlaysAfter() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            FakeSonos.Gate volume = rig.sonos.hold(Step.SET_VOLUME, 1);
            FakeSonos.Gate audio = rig.sonos.hold(Step.PLAY, 1);
            CommandId first = play(rig, 1, favourite(null, 30));
            volume.awaitEntered();
            CommandId second = play(rig, 2, otherFavourite(null, null));
            Eventually.await("the second play to wait for T read", () -> rig.locks.probe().topologyQueueLength() == 1);

            volume.release();
            audio.awaitEntered();
            Eventually.await("the second play to wait for C", () -> rig.locks.probe().coordinatorQueueLength(
                FakeIds.player(1)) == 1);
            assertThat(rig.sonos.calls().stream().filter(call -> call.startsWith("playFavourite")).toList())
                .containsExactly("playFavourite(1)");

            audio.release();
            rig.await(first);
            rig.await(second);

            assertThat(favouritesPlayed(rig)).containsExactly("FV:2/1",
                "FV:2/2");
            assertThat(rig.sonos.calls().stream().filter(call -> call.startsWith("playFavourite")).toList())
                .containsExactly("playFavourite(1)", "playFavourite(1)");
            assertThat(rig.sonos.calls().indexOf("setVolume(2,30)")).isLessThan(rig.sonos.calls().indexOf(
                "playFavourite(1)"));
        }
    }

    @Test
    void aPlayThatRegroupsLetsNoReaderReachTheCoordinatorBetweenTheRegroupAndItsPlay() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            FakeSonos.Gate join = rig.sonos.hold(Step.JOIN, 2);
            FakeSonos.Gate audio = rig.sonos.hold(Step.PLAY, 1);
            CommandId first = play(rig, 1, favourite(List.of("room_2"), null));
            join.awaitEntered();
            CommandId second = play(rig, 2, otherFavourite(null, null));
            Eventually.await("the second play to wait for T read", () -> rig.locks.probe().topologyQueueLength() == 1);

            join.release();
            audio.awaitEntered();
            Eventually.await("the second play to wait for C", () -> rig.locks.probe().coordinatorQueueLength(
                FakeIds.player(1)) == 1);
            assertThat(rig.sonos.calls().stream().filter(call -> call.startsWith("playFavourite")).toList())
                .containsExactly("playFavourite(1)");

            audio.release();
            rig.await(first);
            rig.await(second);

            assertThat(favouritesPlayed(rig)).containsExactly("FV:2/1",
                "FV:2/2");
            assertThat(rig.sonos.calls().stream().filter(call -> call.startsWith("playFavourite")).toList())
                .containsExactly("playFavourite(1)", "playFavourite(1)");
        }
    }

    @Test
    void twoTopologyCommandsRunInTheOrderTheyReachedTheWriteLock() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2, 3, 4)) {
            FakeSonos.Gate gate = rig.sonos.hold(Step.JOIN, 2);
            CommandId first = rig.commands.group("room_2", Bodies.json("{\"to\":\"room_1\"}"), SonosRig.CLIENT);
            gate.awaitEntered();
            CommandId second = rig.commands.group("room_3", Bodies.json("{\"to\":\"room_1\"}"), SonosRig.CLIENT);
            Eventually.await("the second to wait for T write", () -> rig.locks.probe().topologyQueueLength() == 1);
            CommandId third = rig.commands.group("room_4", Bodies.json("{\"to\":\"room_1\"}"), SonosRig.CLIENT);
            Eventually.await("the third to wait for T write", () -> rig.locks.probe().topologyQueueLength() == 2);

            gate.release();
            rig.await(first);
            rig.await(second);
            rig.await(third);

            assertThat(rig.sonos.calls().stream().filter(call -> call.startsWith("join") || call.startsWith("leave"))
                .toList()).containsExactly("join(2,1)", "join(3,1)", "join(4,1)");
        }
    }

    @Test
    void aSeededStressOfGroupingAndPlaysLeavesEveryCommandFinalAndNoRuleBroken() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2, 3, 4)) {
            Random random = new Random(20261208L);
            List<CommandId> ids = new ArrayList<>();
            int finished = 0;
            for (int i = 0; i < 1200; i++) {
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

    private static CommandId enqueueRandom(SonosRig rig, String room, Random random) {
        String other = "room_" + (1 + random.nextInt(4));
        List<String> members = other.equals(room) ? List.of() : List.of(other);
        int number = room.charAt(room.length() - 1) - '0';
        return switch (random.nextInt(9)) {
            case 0 -> rig.commands.group(room, Bodies.json("{\"to\":\"" + other + "\"}"), SonosRig.CLIENT);
            case 1 -> rig.commands.ungroup(room, SonosRig.CLIENT);
            case 2 -> rig.commands.transport(room, Action.PLAY, SonosRig.CLIENT);
            case 3 -> play(rig, number, favourite(null, null));
            case 4 -> play(rig, number, favourite(members, random.nextInt(61)));
            case 5 -> play(rig, number, favourite(members, null));
            case 6 -> rig.queues.enqueue(rig.room(number), new StreamSpec(StreamUrls.target(STREAM_URL, "T"),
                members, random.nextInt(61)), SonosRig.CLIENT);
            case 7 -> rig.commands.setVolume(room, Bodies.value(random.nextInt(101)), SonosRig.CLIENT);
            default -> rig.commands.groupVolume(room, Bodies.value(random.nextInt(101)), SonosRig.CLIENT);
        };
    }
}
