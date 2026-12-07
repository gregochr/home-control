package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.upnp.DeviceDescription;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;

/**
 * Finds speakers and confirms their households over TCP (PLAN 5.2). SSDP first; if that finds nothing, each seed;
 * if that finds nothing, the last known addresses. A speaker counts only once a {@code GetHouseholdID} to its
 * address answers, and an SSDP reply only if the answer is the household it claimed: the header is a claim anyone
 * on the LAN can send, and a spoofed second household would leave every room unresolved.
 */
final class HouseholdFinder {

    /**
     * What a search found.
     *
     * @param method how it was found
     * @param confirmed the speakers whose household was confirmed
     */
    record Result(Discovery method, List<SsdpReplies.Found> confirmed) {

        /**
         * Copies the speakers.
         *
         * @throws NullPointerException if a part is null
         */
        Result {
            confirmed = List.copyOf(confirmed);
        }
    }

    private static final String UDN_PREFIX = "uuid:";

    private final SsdpSearch ssdp;
    private final SonosCalls calls;
    private final List<InetSocketAddress> seeds;
    private final SpeakerEndpointPolicy policy;
    private final Clock clock;
    private final Duration confirmTimeout;

    HouseholdFinder(SsdpSearch ssdp, SonosCalls calls, List<InetSocketAddress> seeds, SpeakerEndpointPolicy policy,
                    Clock clock, Duration confirmTimeout) {
        this.ssdp = ssdp;
        this.calls = calls;
        this.seeds = List.copyOf(seeds);
        this.policy = policy;
        this.clock = clock;
        this.confirmTimeout = confirmTimeout;
    }

    Result find(Collection<InetSocketAddress> lastKnown) {
        List<SsdpReplies.Found> confirmed = new ArrayList<>();
        for (SsdpReplies.Found claim : ssdp.search().found()) {
            Optional<String> household = household(claim.address());
            if (household.isPresent() && household.get().equals(claim.household())) {
                confirmed.add(claim);
            }
        }
        if (!confirmed.isEmpty()) {
            return new Result(Discovery.SSDP, confirmed);
        }
        confirmed = probe(seeds);
        if (confirmed.isEmpty()) {
            confirmed = probe(lastKnown);
        }
        return new Result(confirmed.isEmpty() ? Discovery.NONE : Discovery.SEED, confirmed);
    }

    private List<SsdpReplies.Found> probe(Collection<InetSocketAddress> addresses) {
        List<SsdpReplies.Found> found = new ArrayList<>();
        for (InetSocketAddress address : addresses) {
            if (!policy.accepts(address)) {
                continue;
            }
            Optional<String> household = household(address);
            Optional<PlayerId> id = household.isPresent() ? playerAt(address) : Optional.empty();
            if (id.isPresent()) {
                found.add(new SsdpReplies.Found(id.get(), household.get(), address));
            }
        }
        return found;
    }

    private Optional<String> household(InetSocketAddress address) {
        return calls.householdId(address, deadline()) instanceof CallResult.Ok<String> ok
            ? Optional.of(ok.value()) : Optional.empty();
    }

    private Optional<PlayerId> playerAt(InetSocketAddress address) {
        if (calls.deviceDescription(address, deadline()) instanceof CallResult.Ok<DeviceDescription> ok
            && ok.value().udn().startsWith(UDN_PREFIX)) {
            return PlayerId.parse(ok.value().udn().substring(UDN_PREFIX.length()));
        }
        return Optional.empty();
    }

    private Instant deadline() {
        return clock.instant().plus(confirmTimeout);
    }
}
