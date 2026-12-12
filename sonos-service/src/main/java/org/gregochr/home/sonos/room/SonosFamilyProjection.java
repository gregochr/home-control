package org.gregochr.home.sonos.room;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.FamilyProjection;

/**
 * Reads the {@code volume}, {@code grouping} and {@code mute} families out of a room's state, and says when a report
 * settles one.
 */
public final class SonosFamilyProjection implements FamilyProjection {

    @Override
    public Object reported(Object reportedState, CommandFamily family) {
        if (!(reportedState instanceof RoomState room)) {
            return null;
        }
        if (SonosKinds.VOLUME.equals(family)) {
            return room.volume() == null ? null : new VolumeValue(room.volume());
        }
        if (SonosKinds.GROUPING.equals(family)) {
            return new GroupingValue(room.coordinator(), room.members());
        }
        if (SonosKinds.MUTE.equals(family)) {
            return room.muted() == null ? null : new MuteValue(room.muted());
        }
        return null;
    }

    @Override
    public boolean settledBy(CommandFamily family, Object settling, Object reported) {
        if (SonosKinds.VOLUME.equals(family)) {
            return settling instanceof VolumeValue want && reported instanceof VolumeValue got
                && want.volume() == got.volume();
        }
        if (SonosKinds.GROUPING.equals(family)) {
            return settling instanceof GroupingValue want && reported instanceof GroupingValue got
                && groupingSettled(want, got);
        }
        if (SonosKinds.MUTE.equals(family)) {
            return settling instanceof MuteValue want && reported instanceof MuteValue got
                && want.muted() == got.muted();
        }
        return false;
    }

    private static boolean groupingSettled(GroupingValue want, GroupingValue got) {
        if (want.coordinator() != null && !want.coordinator().equals(got.coordinator())) {
            return false;
        }
        if (want.members().size() == 1) {
            return got.members().size() == 1 && got.members().containsAll(want.members());
        }
        return got.members().containsAll(want.members());
    }
}
