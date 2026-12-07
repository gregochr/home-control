package org.gregochr.home.sonos.upnp.link;

import java.util.Objects;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;

/**
 * One service on one player: the unit a subscription, a full read and an applied-event counter are kept for.
 *
 * @param player the player
 * @param service the service
 */
record LinkKey(PlayerId player, EventService service) {

    LinkKey {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(service, "service");
    }

    @Override
    public String toString() {
        return "LinkKey[player=" + player.hashed() + ", service=" + service + "]";
    }
}
