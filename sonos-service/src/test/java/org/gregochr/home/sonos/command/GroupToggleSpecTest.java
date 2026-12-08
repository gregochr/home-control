package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.gregochr.home.sonos.room.GroupingValue;
import org.gregochr.home.sonos.room.SonosKinds;
import org.junit.jupiter.api.Test;

/** What a group toggle projects before it runs. */
class GroupToggleSpecTest {

    private final GroupToggleSpec spec = new GroupToggleSpec("room_2", "room_1");

    @Test
    void itDependsOnTheGroupingFamilyAndReadsAtRunTime() {
        assertThat(spec.name()).isEqualTo("group-toggle");
        assertThat(spec.dependsOn()).isEqualTo(Set.of(SonosKinds.GROUPING));
        assertThat(spec.readsAtRunTime()).isTrue();
    }

    @Test
    void aRoomInTheDefaultsGroupProjectsToLeaving() {
        assertThat(spec.desired(new GroupingValue("room_1", List.of("room_1", "room_2"))))
            .isEqualTo(new GroupingValue("room_2", List.of("room_2")));
    }

    @Test
    void aRoomAloneProjectsToJoiningTheDefault() {
        assertThat(spec.desired(new GroupingValue("room_2", List.of("room_2"))))
            .isEqualTo(new GroupingValue(null, List.of("room_1", "room_2")));
    }

    @Test
    void aRoomInAnotherGroupProjectsToJoiningTheDefault() {
        assertThat(spec.desired(new GroupingValue("room_3", List.of("room_2", "room_3"))))
            .isEqualTo(new GroupingValue(null, List.of("room_1", "room_2")));
    }

    @Test
    void anUnknownStateBeforeProjectsToNothing() {
        assertThat(spec.desired(null)).isNull();
        assertThat(spec.desired("x")).isNull();
    }
}
