package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/**
 * What a play's publication gives up of each room's settling: only the rooms whose grouping changed or whose volume it
 * wrote, through the ledger the play's context carries. A room it left alone keeps what it is settling to.
 */
class PlaySettlingTest {

    private static FavouriteSpec favourite(List<String> members, Integer volume) {
        return new FavouriteSpec("fav_a", "FV:2/1", members, volume);
    }

    @Test
    void aPlayThatChangesOneRoomsGroupingGivesUpThatRoomsSettlingAndKeepsTheOthers() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2, 3)) {
            rig.runQueued(2, new SetVolumeSpec(10, 60));
            rig.runQueued(3, new SetVolumeSpec(12, 60));
            assertThat(rig.store.get(rig.room(2)).desired()).as("room 2 is settling").isNotNull();
            assertThat(rig.store.get(rig.room(3)).desired()).as("room 3 is settling").isNotNull();

            Outcome outcome = rig.runQueued(1, favourite(List.of("room_2"), null));

            assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.store.get(rig.room(2)).desired()).as("room 2 joined room 1: its grouping changed")
                .isNull();
            assertThat(rig.store.get(rig.room(3)).desired()).as("room 3 was left alone").isNotNull();
        }
    }

    @Test
    void aPlayThatChangesNoGroupingAndWritesNoVolumeKeepsEveryRoomsSettling() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.runQueued(2, new SetVolumeSpec(10, 60));
            assertThat(rig.store.get(rig.room(2)).desired()).as("room 2 is settling").isNotNull();

            Outcome outcome = rig.runQueued(1, favourite(null, null));

            assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
            assertThat(rig.store.get(rig.room(2)).desired()).isNotNull();
        }
    }
}
