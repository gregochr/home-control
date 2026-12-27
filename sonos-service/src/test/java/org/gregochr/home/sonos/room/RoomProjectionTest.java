package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.junit.jupiter.api.Test;

/** The projection of a room's reported state: volume, grouping, and whether the room is online. */
class RoomProjectionTest {

    @Test
    void theProjectionReadsVolumeAndGroupingOutOfARoomsReportedState() {
        SonosFamilyProjection projection = new SonosFamilyProjection();
        RoomState state = new RoomState("id", true, false, "kitchen", List.of("kitchen", "study"), "PLAYING", 22,
            false, false, null, null, null, null, null, null, null);

        assertThat(projection.reported(state, SonosKinds.VOLUME)).isEqualTo(new VolumeValue(22));
        assertThat(projection.reported(state, SonosKinds.GROUPING)).isEqualTo(new GroupingValue("kitchen",
            List.of("kitchen", "study")));
        assertThat(projection.reported(state, CommandFamily.of("other"))).isNull();
        assertThat(projection.reported(RoomState.asleep("id"), SonosKinds.VOLUME)).isNull();
        assertThat(projection.reported("not a room", SonosKinds.VOLUME)).isNull();
    }

    @Test
    void theProjectionReadsTheMuteOfARoomAndNothingWhenItIsNotKnown() {
        SonosFamilyProjection projection = new SonosFamilyProjection();
        RoomState muted = new RoomState("id", true, false, "kitchen", List.of("kitchen"), "PLAYING", 22, true,
            false, null, null, null, null, null, null, null);
        RoomState unmuted = new RoomState("id", true, false, "kitchen", List.of("kitchen"), "PLAYING", 22, false,
            false, null, null, null, null, null, null, null);

        assertThat(projection.reported(muted, SonosKinds.MUTE)).isEqualTo(new MuteValue(true));
        assertThat(projection.reported(unmuted, SonosKinds.MUTE)).isEqualTo(new MuteValue(false));
        assertThat(projection.reported(RoomState.asleep("id"), SonosKinds.MUTE)).isNull();
        assertThat(projection.reported("not a room", SonosKinds.MUTE)).isNull();
    }

    @Test
    void muteSettlesOnlyWhenTheReportedMuteIsTheOneWanted() {
        SonosFamilyProjection projection = new SonosFamilyProjection();

        assertThat(projection.settledBy(SonosKinds.MUTE, new MuteValue(true), new MuteValue(true))).isTrue();
        assertThat(projection.settledBy(SonosKinds.MUTE, new MuteValue(false), new MuteValue(false))).isTrue();
        assertThat(projection.settledBy(SonosKinds.MUTE, new MuteValue(true), new MuteValue(false))).isFalse();
        assertThat(projection.settledBy(SonosKinds.MUTE, new MuteValue(false), new MuteValue(true))).isFalse();
        assertThat(projection.settledBy(SonosKinds.MUTE, "x", new MuteValue(true))).isFalse();
        assertThat(projection.settledBy(SonosKinds.MUTE, new MuteValue(true), null)).isFalse();
        assertThat(projection.settledBy(SonosKinds.MUTE, new VolumeValue(1), new VolumeValue(1))).isFalse();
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
}
