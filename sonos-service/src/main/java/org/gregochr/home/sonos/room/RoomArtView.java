package org.gregochr.home.sonos.room;

import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;

/**
 * A room's art as one snapshot, taken under the assembler's lock: the same read that produced the room's reported
 * {@code art}, with the coordinator and the topology it was judged against.
 *
 * @param id the keyed id of the art, or null if the room has none (or none that can be fetched)
 * @param reference the reference the id stands for, or null with it; never shown
 * @param coordinator the player that coordinates the room's group, which the art is the art of
 * @param topology the topology the catalogue was built from, or null before the first
 */
public record RoomArtView(String id, ArtRef reference, PlayerId coordinator, Topology topology) {

    @Override
    public String toString() {
        return "RoomArtView[hasArt=" + (id != null) + "]";
    }
}
