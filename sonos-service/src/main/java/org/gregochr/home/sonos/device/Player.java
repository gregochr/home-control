package org.gregochr.home.sonos.device;

import java.net.InetSocketAddress;
import java.util.Objects;

/**
 * A visible player, which is a room.
 *
 * @param id the player's id
 * @param roomName the room's name, cleaned of control characters
 * @param address the host and port from its {@code Location}
 * @param bootSeq the boot sequence number, which changes when the player restarts
 */
public record Player(PlayerId id, String roomName, InetSocketAddress address, long bootSeq) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if the id, the name or the address is null
     */
    public Player {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(roomName, "roomName");
        Objects.requireNonNull(address, "address");
    }

    @Override
    public String toString() {
        return "Player[roomName=" + roomName + ", bootSeq=" + bootSeq + "]";
    }
}
