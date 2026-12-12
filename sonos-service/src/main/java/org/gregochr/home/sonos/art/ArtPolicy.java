package org.gregochr.home.sonos.art;

import java.net.InetSocketAddress;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.sonos.device.ArtShape;
import org.gregochr.home.sonos.device.ArtSource;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;

/**
 * Chooses which speaker to ask for a piece of art (STEP-8, "Choosing the source"). It decides only that: every
 * address rule is the {@link ArtSource}'s, below this layer, so nothing here can bypass it.
 * <ul>
 *   <li>A speaker-relative path is asked of the coordinator for room art, and for a favourite's art of the online
 *       player with the lowest hashed id, so the choice is the same every time and the cache sees one source.
 *   <li>An absolute URL names its speaker: the player whose current address, as {@code host:port}, is the URL's
 *       authority. A URL with no explicit port, or with an address no player has, matches nothing and is no art; it is
 *       never redirected to another speaker.
 * </ul>
 * A chosen speaker that is known to be offline is not asked.
 */
final class ArtPolicy {

    /** Who to ask, or why nobody. */
    sealed interface Choice {
    }

    /**
     * Ask this player.
     *
     * @param player the player
     */
    record Chosen(PlayerId player) implements Choice {
    }

    /** No speaker holds this art, so there is nothing to fetch. It is an in-memory answer and is not cached. */
    record NoSource() implements Choice {
    }

    /**
     * The speaker to ask is offline, or there is none online.
     *
     * @param detail what is offline, safe to show
     */
    record Offline(String detail) implements Choice {
    }

    private final SonosTransport transport;
    private final ArtSource source;

    ArtPolicy(SonosTransport transport, ArtSource source) {
        this.transport = transport;
        this.source = source;
    }

    /**
     * Chooses the speaker.
     *
     * @param target what the art reference names
     * @param roomCoordinator the coordinator of the room whose art it is, or null for a favourite's art
     * @param topology the household the choice is made in, or null before the first read
     * @return the choice
     */
    Choice choose(ArtShape.Target target, PlayerId roomCoordinator, Topology topology) {
        return switch (target) {
            case ArtShape.Absolute absolute -> named(absolute.authority(), topology);
            case ArtShape.Relative _ -> roomCoordinator != null ? asked(roomCoordinator) : lowestOnline(topology);
        };
    }

    private Choice named(String authority, Topology topology) {
        List<Player> players = topology == null ? List.of() : topology.players();
        return players.stream().map(Player::id).filter(player -> hasAuthority(player, authority)).findFirst()
            .<Choice>map(this::asked).orElseGet(NoSource::new);
    }

    private boolean hasAuthority(PlayerId player, String authority) {
        return source.address(player).map(ArtPolicy::authorityOf).filter(authority::equals).isPresent();
    }

    private static String authorityOf(InetSocketAddress address) {
        return address.getAddress() == null ? "" : address.getAddress().getHostAddress() + ":" + address.getPort();
    }

    private Choice asked(PlayerId player) {
        return transport.status(player).online() ? new Chosen(player)
            : new Offline("The speaker the art is on is offline");
    }

    private Choice lowestOnline(Topology topology) {
        Optional<PlayerId> lowest = (topology == null ? List.<Player>of() : topology.players()).stream()
            .map(Player::id).filter(player -> transport.status(player).online())
            .min(Comparator.comparing(PlayerId::hashed));
        return lowest.<Choice>map(Chosen::new).orElseGet(() -> new Offline("No speaker is online"));
    }
}
