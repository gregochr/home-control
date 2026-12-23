package org.gregochr.home.sonos.device;

import java.net.InetSocketAddress;
import java.util.Objects;

/**
 * A player that is in the topology but is not a room, kept only so that it is never mistaken for one.
 *
 * @param id the player's id
 * @param kind why it is not a room
 * @param address its host and port, or null if it gave none that is accepted: a bonded player fetches a relayed
 *     stream itself
 * @param coordinator the coordinator of the group it was listed in, or null if not known
 */
public record NonRoom(PlayerId id, Kind kind, InetSocketAddress address, PlayerId coordinator) {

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

    /**
     * A player of which only the id is known.
     *
     * @param id the player's id
     * @param kind why it is not a room
     */
    public NonRoom(PlayerId id, Kind kind) {
        this(id, kind, null, null);
    }

    @Override
    public String toString() {
        return "NonRoom[kind=" + kind + "]";
    }
}
