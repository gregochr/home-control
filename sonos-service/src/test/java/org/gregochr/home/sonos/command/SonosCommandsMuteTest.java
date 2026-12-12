package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.command.MuteSpec.Action;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.VanishedDevice;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** The enqueue path of the mute commands: what is answered at once, and what is queued. */
class SonosCommandsMuteTest {

    private static ProblemType rejected(Runnable call) {
        try {
            call.run();
        } catch (CommandRejectedException e) {
            return e.problem().type();
        }
        throw new AssertionError("The command was accepted");
    }

    @Test
    void everyMuteActionIsQueuedOnTheRoomWithAnId() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            for (Action action : Action.values()) {
                CommandId id = rig.commands.mute("room_2", action, "a");

                assertThat(rig.queues.status(id).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
            }
        }
    }

    @Test
    void beforeTheHouseholdHasBeenReadItIs503() throws Exception {
        try (SonosRig rig = SonosRig.empty()) {
            assertThat(rejected(() -> rig.commands.mute("room_1", Action.MUTE, "a")))
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
        }
    }

    @Test
    void whenEverySpeakerRefusesTheServiceTheAnswerIsApiDisabled() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            rig.sonos.statusOf(1, true, true);
            rig.sonos.statusOf(2, true, true);

            assertThat(rejected(() -> rig.commands.mute("room_1", Action.TOGGLE, "a")))
                .isEqualTo(ProblemType.API_DISABLED);
        }
    }

    @Test
    void aRoomWhoseOwnSpeakerRefusesTheServiceIsApiDisabledAndItsNeighbourIsNot() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            rig.sonos.statusOf(1, true, true);

            assertThat(rejected(() -> rig.commands.mute("room_1", Action.MUTE, "a")))
                .isEqualTo(ProblemType.API_DISABLED);
            assertThat(rig.commands.mute("room_2", Action.MUTE, "a")).isNotNull();
        }
    }

    @Test
    void anOfflineRoomIs503() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            rig.sonos.statusOf(1, false, false);

            assertThat(rejected(() -> rig.commands.mute("room_1", Action.UNMUTE, "a")))
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
        }
    }

    @Test
    void aGroupMembersMuteDoesNotNeedItsCoordinatorOnline() throws Exception {
        try (SonosRig rig = SonosRig.planning()) {
            rig.sonos.publish(Topologies.grouped(1, 1, 2));
            rig.sonos.statusOf(1, false, false);

            assertThat(rig.commands.mute("room_2", Action.MUTE, "a")).isNotNull();
        }
    }

    @Test
    void aSleepingRoomIs503() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            Topology visible = Topologies.of(2, 1);
            rig.sonos.publish(new Topology(visible.players(), visible.groups(), List.of(), List.of(
                new VanishedDevice(FakeIds.player(2), VanishedDevice.SLEEPING_REASON)), 2));

            assertThat(rejected(() -> rig.commands.mute("room_2", Action.MUTE, "a")))
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
        }
    }

    @Test
    void anUnknownMalformedOrGoneRoomIs404() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            assertThat(rejected(() -> rig.commands.mute("kitchen", Action.MUTE, "a")))
                .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(rejected(() -> rig.commands.mute("Not A Key!", Action.MUTE, "a")))
                .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            rig.sonos.publish(Topologies.of(2, 1));
            assertThat(rejected(() -> rig.commands.mute("room_2", Action.MUTE, "a")))
                .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        }
    }
}
