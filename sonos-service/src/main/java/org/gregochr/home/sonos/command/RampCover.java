package org.gregochr.home.sonos.command;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.Catalogue;

/** Whether a ramp covers any of some players: installed on one of their rooms, or tracking one as a member. */
public final class RampCover {

    private RampCover() {
    }

    /**
     * Tells whether a ramp is installed on a room of the players, or tracks one of them as a member.
     *
     * @param catalogue the rooms
     * @param players the players
     * @param ramps the ramp installed on a resource
     * @return true if one covers them
     */
    public static boolean covers(Catalogue catalogue, Collection<PlayerId> players,
                          Function<ResourceId, Optional<RampView>> ramps) {
        List<ResourceId> rooms = players.stream().flatMap(player -> catalogue.roomOf(player).stream())
            .map(Catalogue.RoomEntry::resource).toList();
        return catalogue.rooms().stream().anyMatch(room -> ramps.apply(room.resource())
            .filter(ramp -> rooms.contains(room.resource())
                || ramp.bases().keySet().stream().anyMatch(rooms::contains))
            .isPresent());
    }
}
