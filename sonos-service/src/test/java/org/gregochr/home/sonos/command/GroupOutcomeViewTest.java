package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.applied;
import static org.gregochr.home.sonos.testing.Outcomes.noop;

import java.util.List;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.room.GroupingValue;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** A group command reports the grouping it observed, even when the assembler is already ahead of its read. */
class GroupOutcomeViewTest {

    @Test
    void theOutcomeIsTheGroupingTheCommandReadAndTheAssemblersNewerStateIsNotOverwritten() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2, 3)) {
            // The assembler is at read 5: room_2 and room_3 are together, room_1 is alone.
            rig.sonos.publish(Topologies.groups(5, new int[] {1}, new int[] {2, 3}));
            // The command's own read is older (read 3) and shows room_2 already in room_1's group.
            rig.sonos.setTopology(Topologies.groups(3, new int[] {1, 2}, new int[] {3}));

            Outcome outcome = rig.run(2, new GroupSpec("room_2", "room_1"));

            assertThat(noop(outcome)).isTrue();
            assertThat(applied(outcome)).isEqualTo(new GroupingValue("room_1", List.of("room_1", "room_2")));
            RoomState room2 = (RoomState) rig.store.get(rig.room(2)).reported();
            assertThat(room2.coordinator()).isEqualTo("room_2");
            assertThat(room2.members()).containsExactly("room_2", "room_3");
        }
    }
}
