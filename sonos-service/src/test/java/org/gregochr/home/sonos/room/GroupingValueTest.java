package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** How a topology becomes a grouping value, and what a played record shows. */
class GroupingValueTest {

    private static Catalogue.RoomEntry room(String key, PlayerId player) {
        return new Catalogue.RoomEntry(ResourceKey.of(key), "id-" + key, player, key, null, 60, false, false);
    }

    private static Catalogue catalogue(int... players) {
        List<Catalogue.RoomEntry> rooms = new ArrayList<>();
        for (int number : players) {
            rooms.add(room("room_" + number, FakeIds.player(number)));
        }
        return new Catalogue(rooms, List.of(), List.of(), List.of());
    }

    @Test
    void aGroupGivesItsCoordinatorAndSortedMembers() {
        GroupingValue value = GroupingValue.of(catalogue(1, 2, 3), Topologies.groups(1, new int[] {3, 1, 2}),
            FakeIds.player(2));
        assertThat(value.coordinator()).isEqualTo("room_3");
        assertThat(value.members()).containsExactly("room_1", "room_2", "room_3");
    }

    @Test
    void beforeTheFirstReadARoomIsAlone() {
        GroupingValue value = GroupingValue.of(catalogue(1), null, FakeIds.player(1));
        assertThat(value.coordinator()).isEqualTo("room_1");
        assertThat(value.members()).containsExactly("room_1");
    }

    @Test
    void aCoordinatorWithNoKeyIsNullAndAMemberWithNoKeyIsLeftOut() {
        GroupingValue value = GroupingValue.of(catalogue(2), Topologies.groups(1, new int[] {1, 2}),
            FakeIds.player(2));
        assertThat(value.coordinator()).isNull();
        assertThat(value.members()).containsExactly("room_2");
    }

    @Test
    void aPlayedRecordNeverShowsItsUri() {
        Played played = new Played("favourite-1", null, "x-sonosapi-stream:secret");
        assertThat(played).hasToString("Played[favourite=favourite-1]");
    }
}
