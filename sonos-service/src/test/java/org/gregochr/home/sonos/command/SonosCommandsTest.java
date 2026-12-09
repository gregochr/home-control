package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.command.VolumeStepSpec.Direction;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.VanishedDevice;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** What the endpoints check before they queue anything, and the order they check it in. */
class SonosCommandsTest {

    private static ProblemType rejected(Runnable call) {
        try {
            call.run();
        } catch (CommandRejectedException e) {
            return e.problem().type();
        }
        throw new AssertionError("The command was accepted");
    }

    @Test
    void anAcceptedCommandIsQueuedAndHasAnId() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            List<CommandId> ids = List.of(
                rig.commands.transport("room_1", Action.PLAY, "a"),
                rig.commands.volumeStep("room_1", Direction.UP, "a"),
                rig.commands.setVolume("room_2", Bodies.value(20), "a"),
                rig.commands.groupVolume("room_2", Bodies.value(20), "a"));

            for (CommandId id : ids) {
                assertThat(rig.queues.status(id).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
            }
        }
    }

    @Test
    void beforeTheHouseholdHasBeenReadEveryCommandIs503() throws Exception {
        try (SonosRig rig = SonosRig.empty()) {
            assertThat(rejected(() -> rig.commands.transport("room_1", Action.PLAY, "a")))
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
            assertThat(rejected(() -> rig.commands.volumeStep("room_1", Direction.UP, "a")))
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
            assertThat(rejected(() -> rig.commands.setVolume("room_1", Bodies.value(1), "a")))
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
            assertThat(rejected(() -> rig.commands.groupVolume("room_1", Bodies.value(1), "a")))
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
        }
    }

    @Test
    void whenEverySpeakerRefusesTheServiceTheAnswerIsApiDisabled() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            rig.sonos.statusOf(1, true, true);
            rig.sonos.statusOf(2, true, true);

            assertThat(rejected(() -> rig.commands.transport("room_1", Action.PLAY, "a")))
                .isEqualTo(ProblemType.API_DISABLED);
        }
    }

    @Test
    void whenOnlyOneSpeakerRefusesOnlyItsRoomsGetApiDisabled() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            rig.sonos.statusOf(1, true, true);

            assertThat(rejected(() -> rig.commands.transport("room_1", Action.PLAY, "a")))
                .isEqualTo(ProblemType.API_DISABLED);
            assertThat(rig.commands.transport("room_2", Action.PLAY, "a")).isNotNull();
        }
    }

    @Test
    void anOfflineRoomIs503() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            rig.sonos.statusOf(1, false, false);

            assertThat(rejected(() -> rig.commands.setVolume("room_1", Bodies.value(1), "a")))
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
        }
    }

    @Test
    void aTransportCommandNeedsItsCoordinatorOnlineAndAVolumeCommandDoesNot() throws Exception {
        try (SonosRig rig = SonosRig.planning()) {
            rig.sonos.publish(Topologies.grouped(1, 1, 2));
            rig.sonos.statusOf(1, false, false);

            assertThat(rejected(() -> rig.commands.transport("room_2", Action.PLAY, "a")))
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
            assertThat(rig.commands.volumeStep("room_2", Direction.UP, "a")).isNotNull();
        }
    }

    @Test
    void aCoordinatorThatRefusesTheServiceIsApiDisabled() throws Exception {
        try (SonosRig rig = SonosRig.planning()) {
            rig.sonos.publish(Topologies.grouped(1, 1, 2));
            rig.sonos.statusOf(1, true, true);

            assertThat(rejected(() -> rig.commands.transport("room_2", Action.PLAY, "a")))
                .isEqualTo(ProblemType.API_DISABLED);
        }
    }

    @Test
    void aSleepingRoomIs503() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            Topology visible = Topologies.of(2, 1);
            rig.sonos.publish(new Topology(visible.players(), visible.groups(), List.of(), List.of(
                new VanishedDevice(FakeIds.player(2), VanishedDevice.SLEEPING_REASON)), 2));

            assertThat(rejected(() -> rig.commands.transport("room_2", Action.PLAY, "a")))
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
        }
    }

    @Test
    void anUnknownMalformedOrGoneRoomIs404() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            assertThat(rejected(() -> rig.commands.transport("kitchen", Action.PLAY, "a")))
                .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(rejected(() -> rig.commands.transport("Not A Key!", Action.PLAY, "a")))
                .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            rig.sonos.publish(Topologies.of(2, 1));
            assertThat(rejected(() -> rig.commands.transport("room_2", Action.PLAY, "a")))
                .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        }
    }

    @Test
    void aHouseholdWithNoPlayersIsNotApiDisabledItsRoomsAreSimplyUnknown() throws Exception {
        try (SonosRig rig = SonosRig.planning(1)) {
            rig.sonos.publish(Topologies.of(2));

            assertThat(rejected(() -> rig.commands.transport("room_1", Action.PLAY, "a")))
                .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        }
    }

    @Test
    void aRoomThatIsInNoGroupIsAcceptedWithoutLookingForItsCoordinator() throws Exception {
        try (SonosRig rig = SonosRig.planning(1)) {
            Topology alone = Topologies.of(2, 1);
            rig.sonos.publish(new Topology(alone.players(), List.of(), List.of(), List.of(), 2));

            CommandId id = rig.commands.transport("room_1", Action.PLAY, "a");

            assertThat(rig.queues.status(id).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
        }
    }

    @Test
    void aBadVolumeBodyIs400() throws Exception {
        try (SonosRig rig = SonosRig.planning(1)) {
            assertThat(rejected(() -> rig.commands.setVolume("room_1", Bodies.value(101), "a")))
                .isEqualTo(ProblemType.INVALID_REQUEST);
            assertThat(rejected(() -> rig.commands.groupVolume("room_1", null, "a")))
                .isEqualTo(ProblemType.INVALID_REQUEST);
        }
    }

    @Test
    void theChecksComeInOrderHouseholdThenRoomThenBodyThenAvailability() throws Exception {
        try (SonosRig empty = SonosRig.empty(); SonosRig rig = SonosRig.planning(1)) {
            assertThat(rejected(() -> empty.commands.setVolume("kitchen", Bodies.value(101), "a")))
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
            assertThat(rejected(() -> rig.commands.setVolume("kitchen", Bodies.value(101), "a")))
                .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            rig.sonos.statusOf(1, false, false);
            assertThat(rejected(() -> rig.commands.setVolume("room_1", Bodies.value(101), "a")))
                .isEqualTo(ProblemType.INVALID_REQUEST);
            assertThatThrownBy(() -> rig.commands.setVolume("room_1", Bodies.value(10), "a"))
                .isInstanceOf(CommandRejectedException.class);
        }
    }
}
