package org.gregochr.home.sonos.upnp.link;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;

/** Builds the {@link HouseholdFinder} of a link from its settings: an SSDP round, and an mDNS one unless it is off. */
final class Finders {

    private Finders() {
    }

    /**
     * Builds the finder.
     *
     * @param settings the link's configuration; its {@code mdnsChannels} is empty when mDNS is off
     * @param clocks the monotonic ticker the rounds and the confirming are measured on
     * @param channel the SSDP socket
     * @param calls the speaker calls that confirm a claim
     * @param policy which addresses and ports a speaker may have
     * @param addresses holds the local address the link accepted, which the mDNS rounds listen on; with none, each
     *     round chooses one afresh from the settings, and never records it
     * @param seen told of each player a reply names
     * @return the finder
     */
    static HouseholdFinder of(LinkSettings settings, LinkClocks clocks, SsdpChannel channel, SonosCalls calls,
                              SpeakerEndpointPolicy policy, SpeakerAddresses addresses, Consumer<PlayerId> seen) {
        LinkTimings timings = settings.timings();
        SsdpSearch ssdp = new SsdpSearch(channel, clocks.ticker(), policy, timings.ssdpSends(),
            timings.ssdpInterval(), timings.ssdpWindow());
        return HouseholdFinder.overTcp(seeing(() -> ssdp.search().found(), seen),
            seeing(mdnsRound(settings, clocks, policy, addresses), seen), calls, settings.seeds(), policy,
            clocks.ticker(), timings.confirmTimeout());
    }

    /**
     * A round that also says which players its replies name. A reply is only a claim, so this is a sign of life and
     * nothing more.
     */
    private static Supplier<List<SsdpReplies.Found>> seeing(Supplier<List<SsdpReplies.Found>> round,
                                                            Consumer<PlayerId> seen) {
        return () -> {
            List<SsdpReplies.Found> found = round.get();
            found.forEach(reply -> seen.accept(reply.id()));
            return found;
        };
    }

    private static Supplier<List<SsdpReplies.Found>> mdnsRound(LinkSettings settings, LinkClocks clocks,
                                                               SpeakerEndpointPolicy policy,
                                                               SpeakerAddresses addresses) {
        if (settings.mdnsChannels().isEmpty()) {
            return List::of;
        }
        LinkTimings timings = settings.timings();
        MdnsChannelFactory channels = new MdnsListenAddress(settings.mdnsChannels().get(), addresses, settings);
        MdnsSearch mdns = new MdnsSearch(channels, clocks.ticker(), policy, timings.mdnsSends(),
            timings.mdnsInterval(), timings.mdnsWindow());
        return () -> mdns.search().found();
    }
}
