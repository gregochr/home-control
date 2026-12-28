package org.gregochr.home.sonos.room;

import java.util.Map;

import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;

/** What a player's group is shown doing, from what its coordinator last reported. */
final class Showing {

    private Showing() {
    }

    /** Whether the group is shown playing, or on the way to it; without a topology a player stands for itself. */
    static boolean playing(Topology read, Map<PlayerId, PlayerParts> parts, PlayerId player) {
        PlayerId coordinator = read == null ? player
            : read.groupOf(player).map(Group::coordinator).orElse(player);
        TransportState state = parts.getOrDefault(coordinator, PlayerParts.EMPTY).transport();
        return state == TransportState.PLAYING || state == TransportState.TRANSITIONING;
    }
}
