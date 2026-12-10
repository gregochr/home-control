package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/**
 * Two things a play must get right about its coordinator: the marker of what it played is recorded while it still holds
 * the coordinator's lock, so plays that share a coordinator leave their markers in the order of their device calls;
 * and a room whose group has no usable coordinator (its address was rejected) is offline, not missing.
 */
class ExecutorPlayCoordinatorTest {

    private static final String STREAM_URL = "http://stream.example.com/a";

    private static FavouriteSpec favourite(List<String> members, Integer volume) {
        return new FavouriteSpec("fav_a", "FV:2/1", members, volume);
    }

    private static StreamSpec stream() {
        return new StreamSpec(StreamUrls.target(STREAM_URL, "Title"), null, null);
    }

    /** Players 1 and 2 in one group whose coordinator could not be accepted. */
    private static Topology groupWithNoCoordinator() {
        Topology flat = Topologies.grouped(2, 1, 2);
        return new Topology(flat.players(), List.of(new Group(null, flat.groups().get(0).members())),
            flat.nonRooms(), flat.vanished(), 2);
    }

    /** Players 1 and 2, each in a group of its own, and the group of player 2 has no usable coordinator. */
    private static Topology secondRoomWithNoCoordinator() {
        Topology flat = Topologies.of(2, 1, 2);
        return new Topology(flat.players(), List.of(flat.groups().get(0),
            new Group(null, flat.groups().get(1).members())), flat.nonRooms(), flat.vanished(), 2);
    }

    private static void assertNoCoordinator(Outcome outcome) {
        Problem problem = problem(outcome);
        assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
        assertThat(problem.extensions()).containsEntry("reason", "no-coordinator");
    }

    @Test
    void aPlaysMarkerIsRecordedWhileItStillHoldsTheCoordinatorSoMarkersFollowTheDeviceCalls() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            List<Boolean> heldAtReport = new CopyOnWriteArrayList<>();
            rig.onReport(() -> heldAtReport.add(rig.locks.holdsCoordinator(FakeIds.player(1))));
            FakeSonos.Gate audio = rig.sonos.hold(Step.PLAY, 1);
            CommandId first = rig.queues.enqueue(rig.room(1), favourite(null, null), SonosRig.CLIENT);
            audio.awaitEntered();
            CommandId second = rig.queues.enqueue(rig.room(2), new FavouriteSpec("fav_b", "FV:2/2", null, null),
                SonosRig.CLIENT);
            Eventually.await("the second play to wait for the coordinator",
                () -> rig.locks.probe().coordinatorQueueLength(FakeIds.player(1)) == 1);
            assertThat(heldAtReport).isEmpty();

            audio.release();
            rig.await(first);
            rig.await(second);

            assertThat(rig.sonos.favouriteIds()).containsExactly("FV:2/1", "FV:2/2");
            assertThat(heldAtReport).isNotEmpty().doesNotContain(false);
        }
    }

    @Test
    void aStreamsMarkerIsRecordedWhileItStillHoldsTheCoordinator() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            List<Boolean> heldAtReport = new CopyOnWriteArrayList<>();
            rig.onReport(() -> heldAtReport.add(rig.locks.holdsCoordinator(FakeIds.player(1))));

            assertThat(rig.runQueued(2, stream())).isEqualTo(new Outcome.Succeeded(false, null));

            assertThat(heldAtReport).isNotEmpty().doesNotContain(false);
        }
    }

    @Test
    void aPlayThatWritesFirstRecordsItsMarkerWhileHoldingTheCoordinatorToo() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            List<Boolean> heldAtMarker = new CopyOnWriteArrayList<>();
            rig.sonos.onCall(call -> {
                if (call.startsWith("playFavourite")) {
                    // The marker is recorded after this call returns; from here on, every report is the marker's.
                    rig.onReport(() -> heldAtMarker.add(rig.locks.holdsCoordinator(FakeIds.player(1))));
                }
            });

            assertThat(rig.runQueued(1, favourite(null, 30))).isEqualTo(new Outcome.Succeeded(false, null));

            assertThat(heldAtMarker).isNotEmpty().doesNotContain(false);
        }
    }

    @Test
    void aPlayRetriedOnAMovedCoordinatorRecordsItsMarkerWhileHoldingTheNewOne() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            List<Boolean> heldAtReport = new CopyOnWriteArrayList<>();
            rig.onReport(() -> heldAtReport.add(rig.locks.holdsCoordinator(FakeIds.player(2))));
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800,
                Step.PLAY));
            rig.sonos.onCall(call -> {
                if (call.equals("playFavourite(1)")) {
                    rig.sonos.setTopology(Topologies.grouped(9, 2, 1));
                }
            });

            Outcome outcome = rig.run(2, favourite(null, null));

            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(heldAtReport).isNotEmpty().doesNotContain(false);
        }
    }

    @Test
    void aRoomWhoseGroupHasNoCoordinatorIsOfflineNotMissingWhateverThePlayDoes() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.setTopology(groupWithNoCoordinator());
            rig.sonos.publish(groupWithNoCoordinator());

            assertNoCoordinator(rig.runQueued(1, favourite(null, null)));
            assertNoCoordinator(rig.runQueued(1, stream()));
            assertNoCoordinator(rig.runQueued(1, favourite(null, 30)));
            assertNoCoordinator(rig.runQueued(1, favourite(List.of("room_2"), null)));
            assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("play") || call.startsWith("setVolume")
                || call.startsWith("join") || call.startsWith("leave"));
        }
    }

    @Test
    void aRoomThatIsNotInTheTopologyAtAllIsStillMissingOnEveryPlayPath() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.setTopology(Topologies.of(2, 2));

            assertThat(problem(rig.runQueued(1, favourite(null, null))).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(problem(rig.runQueued(1, favourite(null, 30))).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(problem(rig.runQueued(1, favourite(List.of("room_2"), null))).type())
                .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        }
    }

    @Test
    void joiningTheGroupOfARoomWhoseCoordinatorIsUnusableIsOfflineNotAnUnknownTarget() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.setTopology(secondRoomWithNoCoordinator());
            rig.sonos.publish(secondRoomWithNoCoordinator());

            assertNoCoordinator(rig.runQueued(1, new GroupSpec("room_1", "room_2")));
            assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("join"));
        }
    }
}
