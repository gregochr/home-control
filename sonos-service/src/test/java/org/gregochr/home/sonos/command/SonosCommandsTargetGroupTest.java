package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/**
 * A join goes to the target room's group coordinator, so that speaker must be online when the command is accepted,
 * even if the target room itself is a member that is online. Leaving needs no such speaker.
 */
class SonosCommandsTargetGroupTest {

    private static final String CLIENT = "a";

    /** Rooms 1 and 2 in one group (1 coordinating), room 3 alone, room 2 the default coordinator, 1 offline. */
    private static SonosRig household() {
        SonosRig rig = SonosRig.empty(TestSettings.of(3, 60, Map.of(), "room_2", Map.of(), Map.of()));
        rig.sonos.publish(Topologies.groups(1, new int[] {1, 2}, new int[] {3}));
        rig.sonos.statusOf(1, false, false);
        return rig;
    }

    private static ProblemType refusal(Runnable call) {
        try {
            call.run();
        } catch (CommandRejectedException e) {
            return e.problem().type();
        }
        throw new AssertionError("The command was accepted");
    }

    @Test
    void aJoinToAMemberWhoseCoordinatorIsOfflineIs503AtEnqueue() throws Exception {
        try (SonosRig rig = household()) {
            assertThat(refusal(() -> rig.commands.group("room_3", Bodies.json("{\"to\":\"room_2\"}"), CLIENT)))
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
        }
    }

    @Test
    void aToggleThatWouldJoinAMemberWhoseCoordinatorIsOfflineIs503AtEnqueue() throws Exception {
        try (SonosRig rig = household()) {
            assertThat(refusal(() -> rig.commands.groupToggle("room_3", CLIENT)))
                .isEqualTo(ProblemType.DEVICE_OFFLINE);
        }
    }

    @Test
    void aToggleThatWouldLeaveIsAcceptedWhileTheGroupsCoordinatorIsOffline() throws Exception {
        try (SonosRig rig = SonosRig.empty(TestSettings.of(3, 60, Map.of(), "room_2", Map.of(), Map.of()))) {
            rig.sonos.publish(Topologies.groups(1, new int[] {1, 2, 3}));
            rig.sonos.statusOf(1, false, false);

            CommandId id = rig.commands.groupToggle("room_3", CLIENT);

            assertThat(rig.queues.status(id)).isPresent();
        }
    }

    @Test
    void anUngroupIsAcceptedWhileTheGroupsCoordinatorIsOffline() throws Exception {
        try (SonosRig rig = household()) {
            CommandId id = rig.commands.ungroup("room_2", CLIENT);

            assertThat(rig.queues.status(id)).isPresent();
        }
    }

    @Test
    void aJoinToAnOnlineCoordinatorIsAccepted() throws Exception {
        try (SonosRig rig = household()) {
            rig.sonos.statusOf(1, true, false);

            CommandId id = rig.commands.group("room_3", Bodies.json("{\"to\":\"room_2\"}"), CLIENT);

            assertThat(rig.queues.status(id)).isPresent();
        }
    }
}
