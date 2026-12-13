package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;
import java.util.List;
import java.util.function.Supplier;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;

/** Builds the {@link HouseholdFinder} of a link from its settings: an SSDP round, and an mDNS one unless it is off. */
final class Finders {

    private Finders() {
    }

    /**
     * Builds the finder.
     *
     * @param settings the link's configuration; its {@code mdnsChannels} is null when mDNS is off
     * @param clocks the monotonic ticker the rounds and the confirming are measured on
     * @param channel the SSDP socket
     * @param calls the speaker calls that confirm a claim
     * @param policy which addresses and ports a speaker may have
     * @param addresses holds the local address the link accepted, which the mDNS rounds listen on
     * @return the finder
     */
    static HouseholdFinder of(LinkSettings settings, LinkClocks clocks, SsdpChannel channel, SonosCalls calls,
                              SpeakerEndpointPolicy policy, SpeakerAddresses addresses) {
        LinkTimings timings = settings.timings();
        SsdpSearch ssdp = new SsdpSearch(channel, clocks.ticker(), policy, timings.ssdpSends(),
            timings.ssdpInterval(), timings.ssdpWindow());
        return new HouseholdFinder(() -> ssdp.search().found(), mdnsRound(settings, clocks, policy, addresses), calls,
            settings.seeds(), policy, clocks.ticker(), timings.confirmTimeout());
    }

    private static Supplier<List<SsdpReplies.Found>> mdnsRound(LinkSettings settings, LinkClocks clocks,
                                                               SpeakerEndpointPolicy policy,
                                                               SpeakerAddresses addresses) {
        if (settings.mdnsChannels() == null) {
            return List::of;
        }
        LinkTimings timings = settings.timings();
        MdnsChannelSource source = settings.mdnsChannels();
        MdnsChannelFactory channels = () -> source.open(addresses.ownAddress().orElseThrow(
            () -> new IOException("There is no accepted local address to listen on")));
        MdnsSearch mdns = new MdnsSearch(channels, clocks.ticker(), policy, timings.mdnsSends(),
            timings.mdnsInterval(), timings.mdnsWindow());
        return () -> mdns.search().found();
    }
}
