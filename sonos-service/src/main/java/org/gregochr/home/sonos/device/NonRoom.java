package org.gregochr.home.sonos.device;

import java.util.Objects;

/**
 * A player that is in the topology but is not a room, kept only so that it is never mistaken for one.
 *
 * @param id the player's id
 * @param kind why it is not a room
 */
public record NonRoom(PlayerId id, Kind kind) {

    /** Why a player is not a room. */
    public enum Kind {

        /** One half of a stereo pair, or another member the speaker marks invisible. */
        INVISIBLE,

        /** A sub or a surround speaker bonded to a home-theatre room. */
        SATELLITE,

        /** A Bridge or Boost, which is never a room, whatever else it says. */
        BRIDGE
    }

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public NonRoom {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
    }
}
