package org.gregochr.home.sonos.upnp;

import java.net.InetSocketAddress;
import java.util.Optional;

import org.gregochr.home.sonos.device.PlayerId;

/** Says where a player is. The topology cache implements it in step 4b; until then a caller supplies it. */
@FunctionalInterface
public interface PlayerLocator {

    /**
     * Finds a player's address.
     *
     * @param player the player
     * @return its address, or empty if the player is not known
     */
    Optional<InetSocketAddress> addressOf(PlayerId player);
}
