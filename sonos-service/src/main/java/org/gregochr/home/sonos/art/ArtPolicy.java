package org.gregochr.home.sonos.art;

import java.net.InetSocketAddress;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.sonos.device.ArtPath;
import org.gregochr.home.sonos.device.ArtShape;
import org.gregochr.home.sonos.device.ArtSource;
import org.gregochr.home.sonos.device.OutsideTarget;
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
 *   <li>Outside art names its host and asks no speaker (ADR-0032): it is {@link Hosted}, whether or not any speaker,
 *       or the room's coordinator, is online.
 * </ul>
 * A chosen speaker that is known to be offline is not asked.
 */
final class ArtPolicy {

    /** Who to ask, or why nobody. */
    sealed interface Choice {
    }

    /**
     * Ask this player for this path.
     *
     * @param player the player
     * @param path the path to ask for
     */
    record Chosen(PlayerId player, ArtPath path) implements Choice {
    }

    /**
     * Fetch it from the outside host it names. No speaker is asked or checked.
     *
     * @param target the host and path
     */
    record Hosted(OutsideTarget target) implements Choice {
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
            case ArtShape.Absolute absolute -> named(absolute, topology);
            case ArtShape.Relative relative -> roomCoordinator != null ? asked(roomCoordinator, relative.path())
                : lowestOnline(relative.path(), topology);
            case ArtShape.Outside outside -> new Hosted(outside.target());
        };
    }

    private Choice named(ArtShape.Absolute absolute, Topology topology) {
        List<Player> players = topology == null ? List.of() : topology.players();
        return players.stream().map(Player::id).filter(player -> hasAuthority(player, absolute.authority()))
            .findFirst().<Choice>map(player -> asked(player, absolute.path())).orElseGet(NoSource::new);
    }

    private boolean hasAuthority(PlayerId player, String authority) {
        return source.address(player).map(ArtPolicy::authorityOf).filter(authority::equals).isPresent();
    }

    private static String authorityOf(InetSocketAddress address) {
        return address.getAddress() == null ? "" : address.getAddress().getHostAddress() + ":" + address.getPort();
    }

    private Choice asked(PlayerId player, ArtPath path) {
        return transport.status(player).online() ? new Chosen(player, path)
            : new Offline("The speaker the art is on is offline");
    }

    private Choice lowestOnline(ArtPath path, Topology topology) {
        Optional<PlayerId> lowest = (topology == null ? List.<Player>of() : topology.players()).stream()
            .map(Player::id).filter(player -> transport.status(player).online())
            .min(Comparator.comparing(PlayerId::hashed));
        return lowest.<Choice>map(player -> new Chosen(player, path))
            .orElseGet(() -> new Offline("No speaker is online"));
    }
}
