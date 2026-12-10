package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.ResourceState;
import org.junit.jupiter.api.Test;

/** The projection of a room's reported state: volume, grouping, and whether the room is online. */
class RoomProjectionTest {

    @Test
    void theProjectionReadsVolumeAndGroupingOutOfARoomsReportedState() {
        SonosFamilyProjection projection = new SonosFamilyProjection();
        RoomState state = new RoomState("id", true, false, "kitchen", List.of("kitchen", "study"), "PLAYING", 22,
            false, false, null, null, null, null);

        assertThat(projection.reported(state, SonosKinds.VOLUME)).isEqualTo(new VolumeValue(22));
        assertThat(projection.reported(state, SonosKinds.GROUPING)).isEqualTo(new GroupingValue("kitchen",
            List.of("kitchen", "study")));
        assertThat(projection.reported(state, CommandFamily.of("other"))).isNull();
        assertThat(projection.reported(RoomState.asleep("id"), SonosKinds.VOLUME)).isNull();
        assertThat(projection.reported("not a room", SonosKinds.VOLUME)).isNull();
    }

    @Test
    void volumeSettlesOnlyWhenTheReportedVolumeIsTheOneWanted() {
        SonosFamilyProjection projection = new SonosFamilyProjection();

        assertThat(projection.settledBy(SonosKinds.VOLUME, new VolumeValue(20), new VolumeValue(20))).isTrue();
        assertThat(projection.settledBy(SonosKinds.VOLUME, new VolumeValue(20), new VolumeValue(21))).isFalse();
        assertThat(projection.settledBy(SonosKinds.VOLUME, "x", new VolumeValue(21))).isFalse();
        assertThat(projection.settledBy(SonosKinds.VOLUME, new VolumeValue(20), null)).isFalse();
        assertThat(projection.settledBy(CommandFamily.of("other"), new VolumeValue(1), new VolumeValue(1)))
            .isFalse();
    }

    @Test
    void groupingSettlesByCoordinatorAndMembers() {
        SonosFamilyProjection projection = new SonosFamilyProjection();
        GroupingValue got = new GroupingValue("a", List.of("a", "b", "c"));

        assertThat(projection.settledBy(SonosKinds.GROUPING, new GroupingValue("a", List.of("a", "b")), got))
            .isTrue();
        assertThat(projection.settledBy(SonosKinds.GROUPING, new GroupingValue(null, List.of("b", "c")), got))
            .isTrue();
        assertThat(projection.settledBy(SonosKinds.GROUPING, new GroupingValue("b", List.of("a")), got)).isFalse();
        assertThat(projection.settledBy(SonosKinds.GROUPING, new GroupingValue("a", List.of("z")), got)).isFalse();
        assertThat(projection.settledBy(SonosKinds.GROUPING, new GroupingValue("a", List.of("a")),
            new GroupingValue("a", List.of("a")))).isTrue();
        assertThat(projection.settledBy(SonosKinds.GROUPING, new GroupingValue("a", List.of("a")), got)).isFalse();
        assertThat(projection.settledBy(SonosKinds.GROUPING, "x", got)).isFalse();
        assertThat(projection.settledBy(SonosKinds.GROUPING, new GroupingValue("a", List.of("a")), "x")).isFalse();
    }

    @Test
    void aRoomIsOfflineUnlessItsReportedStateSaysOnline() {
        SonosAvailability availability = new SonosAvailability();
        var id = SonosKinds.HOME;
        RoomState online = new RoomState("id", true, false, null, List.of(), null, null, null, null, null, null,
            null, null);

        assertThat(availability.offline(id, new ResourceState(online, null, null))).isFalse();
        assertThat(availability.offline(id, new ResourceState(RoomState.asleep("id"), null, null))).isTrue();
        assertThat(availability.offline(id, new ResourceState(GoneState.of("id"), null, null))).isTrue();
        assertThat(availability.offline(id, ResourceState.EMPTY)).isTrue();
    }
}
