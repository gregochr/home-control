package org.gregochr.home.sonos.upnp.link;

import java.util.Comparator;
import java.util.Optional;
import java.util.function.Predicate;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;

/** Picks the anchor: the player ZoneGroupTopology and ContentDirectory are subscribed on. */
final class Anchors {

    private Anchors() {
    }

    /**
     * The online visible player with the lowest hashed id.
     *
     * @param topology the household
     * @param online says whether a player is online
     * @return the anchor, or empty if no visible player is online
     */
    static Optional<Player> of(Topology topology, Predicate<PlayerId> online) {
        return topology.players().stream().filter(player -> online.test(player.id()))
            .min(Comparator.comparing(player -> player.id().hashed()));
    }
}
