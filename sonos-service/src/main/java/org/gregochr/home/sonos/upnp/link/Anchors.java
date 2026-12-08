package org.gregochr.home.sonos.upnp.link;

import java.util.Comparator;
import java.util.Optional;
import java.util.function.Predicate;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;

/**
 * Picks the anchor: the player ZoneGroupTopology and ContentDirectory are subscribed on. The choice is sticky: the
 * current anchor stays the anchor for as long as it is in the household and online, so a lower id appearing, or a
 * resync, never moves the subscriptions (each move costs two SUBSCRIBEs and two UNSUBSCRIBEs). Only when the anchor
 * is gone or offline is another chosen: the online visible player with the lowest hashed id.
 */
final class Anchors {

    private PlayerId current;

    /**
     * The anchor now.
     *
     * @param topology the household
     * @param online says whether a player is online
     * @return the anchor, or empty if no visible player is online
     */
    synchronized Optional<Player> of(Topology topology, Predicate<PlayerId> online) {
        Optional<Player> kept = Optional.ofNullable(current).flatMap(topology::player)
            .filter(player -> online.test(player.id()));
        Optional<Player> anchor = kept.or(() -> topology.players().stream()
            .filter(player -> online.test(player.id()))
            .min(Comparator.comparing(player -> player.id().hashed())));
        current = anchor.map(Player::id).orElse(null);
        return anchor;
    }
}
