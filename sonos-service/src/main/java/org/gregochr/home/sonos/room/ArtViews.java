package org.gregochr.home.sonos.room;

import java.util.Map;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;

/** Reads a room's art out of what the assembler holds. It holds nothing and must be called under the lock. */
final class ArtViews {

    private ArtViews() {
    }

    /**
     * A room's art and the coordinator it belongs to.
     *
     * @param catalogue the catalogue as last built
     * @param topology the topology the rooms are judged against, or null before the first
     * @param parts what each player last reported
     * @param ids makes the art ids
     * @param key the room's key
     * @return the view, or null if no such room is in the catalogue; a sleeping room has no art
     */
    static RoomArtView of(Catalogue catalogue, Topology topology, Map<PlayerId, PlayerParts> parts, ArtIds ids,
                          ResourceKey key) {
        Catalogue.RoomEntry room = catalogue.room(key).orElse(null);
        if (room == null) {
            return null;
        }
        if (room.sleeping()) {
            return new RoomArtView(null, null, room.player(), topology);
        }
        PlayerId coordinator = StateProjector.coordinatorOf(room, topology);
        ArtRef reference = StateProjector.artRef(parts.getOrDefault(coordinator, PlayerParts.EMPTY), ids.rules());
        return new RoomArtView(StateProjector.idOf(reference, ids), reference, coordinator, topology);
    }
}
