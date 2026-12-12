package org.gregochr.home.sonos.upnp.link;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.Optional;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtPath;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.ArtSource;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.upnp.ArtFetcher;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;

/**
 * The {@link ArtSource} the service uses, and the place every art fetch rule is enforced (STEP-8, "The fetch rules"),
 * right next to the HTTP client and below the {@code art} layer, which therefore cannot bypass them. Before a request
 * is made, the player must be in the current household, and its address must:
 * <ol>
 *   <li>be accepted by the {@link SpeakerEndpointPolicy} (which decides the ports a speaker may have);
 *   <li>lie on the subnet the service advertises its event callback on (if that subnet is not known, nothing is
 *       fetched);
 *   <li>not be in {@code 100.64.0.0/10}, the tailnet;
 *   <li>not be one of the host's own addresses.
 * </ol>
 * The URL is then built from the player's address and the validated path, and its raw authority must equal the
 * player's {@code host:port} again, so nothing in the path can have redirected the request to another host.
 *
 * <p>A player is an unauthenticated claim on the LAN, as for every UPnP call (ADR-0030): these rules bound what such a
 * claim can make the service fetch, not who made it. The address is checked and then connected to separately, so a
 * lease that changes in those milliseconds could send an art path to the address's new holder; that is accepted.
 */
public final class LinkArtSource implements ArtSource, AutoCloseable {

    private static final int TAILNET_FIRST = 100;
    private static final int TAILNET_SECOND_FIRST = 64;
    private static final int TAILNET_SECOND_LAST = 127;
    private static final int OCTET_MASK = 0xFF;

    private final Supplier<Optional<Topology>> topology;
    private final SpeakerEndpointPolicy policy;
    private final AdvertisedSubnet subnet;
    private final OwnAddresses own;
    private final ArtFetcher fetcher;

    /**
     * Creates the source.
     *
     * @param topology the household as last read
     * @param policy which speaker addresses and ports are accepted
     * @param subnet the subnet the service advertises on
     * @param own says whether an address is the host's own
     * @param fetcher makes the requests
     */
    public LinkArtSource(Supplier<Optional<Topology>> topology, SpeakerEndpointPolicy policy,
                         AdvertisedSubnet subnet, OwnAddresses own, ArtFetcher fetcher) {
        this.topology = topology;
        this.policy = policy;
        this.subnet = subnet;
        this.own = own;
        this.fetcher = fetcher;
    }

    @Override
    public ArtResult fetch(PlayerId source, ArtPath path, Deadline deadline) {
        Optional<InetSocketAddress> found = address(source);
        if (found.isEmpty()) {
            return new ArtResult.SourceGone();
        }
        InetSocketAddress address = found.get();
        Optional<ArtRefusal> refusal = refusal(address);
        if (refusal.isPresent()) {
            return new ArtResult.Refused(refusal.get());
        }
        return fetchOver(address, path.value(), deadline);
    }

    /**
     * Fetches a path from an address that has passed the address rules, if the URL it makes names that address and
     * nothing else.
     *
     * @param address the player's address
     * @param path the path and query
     * @param deadline when the fetch must be over
     * @return the result; refused for its authority if the URL would not be the player's
     */
    ArtResult fetchOver(InetSocketAddress address, String path, Deadline deadline) {
        return target(address, path).<ArtResult>map(target -> fetcher.fetch(target, deadline))
            .orElseGet(() -> new ArtResult.Refused(ArtRefusal.AUTHORITY));
    }

    /**
     * Builds the URL from the player's address and a path, and checks that its raw authority is that address and port
     * and nothing else, so no path can move the request to another host.
     *
     * @param address the player's address
     * @param path the path and query
     * @return the URL, or empty if it does not parse or its authority is not the player's
     */
    static Optional<URI> target(InetSocketAddress address, String path) {
        String authority = address.getAddress().getHostAddress() + ":" + address.getPort();
        try {
            URI target = URI.create("http://" + authority + path);
            return authority.equals(target.getRawAuthority()) ? Optional.of(target) : Optional.empty();
        } catch (IllegalArgumentException e) {
            // A path the URI syntax refuses cannot name this speaker.
            return Optional.empty();
        }
    }

    @Override
    public void close() {
        fetcher.close();
    }

    @Override
    public Optional<InetSocketAddress> address(PlayerId player) {
        return topology.get().flatMap(known -> known.player(player)).map(Player::address);
    }

    private Optional<ArtRefusal> refusal(InetSocketAddress address) {
        InetAddress host = address.getAddress();
        if (host == null || !policy.accepts(address)) {
            return Optional.of(ArtRefusal.ENDPOINT);
        }
        if (subnet.prefix().filter(prefix -> prefix.contains(host)).isEmpty()) {
            return Optional.of(ArtRefusal.SUBNET);
        }
        if (inTailnet(host)) {
            return Optional.of(ArtRefusal.TAILNET);
        }
        return own.isOwn(host) ? Optional.of(ArtRefusal.OWN_ADDRESS) : Optional.empty();
    }

    /**
     * Tells whether an address is in the tailnet range 100.64.0.0/10, which only an IPv4 address can be.
     *
     * @param host the address
     * @return true if it is in the range
     */
    static boolean inTailnet(InetAddress host) {
        if (!(host instanceof Inet4Address)) {
            return false;
        }
        byte[] octets = host.getAddress();
        int second = octets[1] & OCTET_MASK;
        return (octets[0] & OCTET_MASK) == TAILNET_FIRST && second >= TAILNET_SECOND_FIRST
            && second <= TAILNET_SECOND_LAST;
    }
}
