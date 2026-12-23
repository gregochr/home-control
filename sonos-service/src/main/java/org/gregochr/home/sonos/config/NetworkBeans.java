package org.gregochr.home.sonos.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.sonos.room.SonosSettings;
import org.gregochr.home.sonos.upnp.OutsideTlsChannel;
import org.gregochr.home.sonos.upnp.StreamingUpstream;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.gregochr.home.sonos.upnp.link.LinkSettings;
import org.gregochr.home.sonos.upnp.link.LinkTimings;
import org.gregochr.home.sonos.upnp.link.LocalAddress;
import org.gregochr.home.sonos.upnp.link.MdnsChannelSource;
import org.gregochr.home.sonos.upnp.link.MdnsChannels;
import org.gregochr.home.sonos.upnp.link.MulticastSsdpChannel;
import org.gregochr.home.sonos.upnp.link.SpeakerAddresses;
import org.gregochr.home.sonos.upnp.link.SsdpChannel;
import org.gregochr.home.sonos.upnp.link.UdpRoute;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * What the link touches on the real network: the multicast socket, the route to a speaker, the address policy and
 * the link's settings. The {@code test} profile leaves these out, so a test supplies its own and no test opens a
 * multicast socket.
 */
@Configuration(proxyBeanMethods = false)
@Profile("!test")
public class NetworkBeans {

    static final int SSDP_PORT = 1900;
    private static final String SSDP_GROUP = "239.255.255.250";
    static final int MDNS_PORT = 5353;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);

    /**
     * The link's configuration, from {@code sonos.*}.
     *
     * @param settings the owner's validated configuration
     * @return the link settings
     */
    @Bean
    LinkSettings linkSettings(SonosSettings settings) {
        List<InetSocketAddress> seeds = settings.seedIps().stream()
            .map(ip -> new InetSocketAddress(ip, SpeakerEndpointPolicy.SPEAKER_PORT)).toList();
        UdpRoute route = new UdpRoute();
        Optional<MdnsChannelSource> mdns = settings.mdns()
            ? Optional.of(MdnsChannels.onTheLan(new InetSocketAddress(settings.mdnsGroup(), MDNS_PORT)))
            : Optional.empty();
        return new LinkSettings(settings.household(), settings.advertiseIp(), route,
            new InetSocketAddress(settings.eventPort()), seeds, LinkTimings.production(), CONNECT_TIMEOUT, mdns);
    }

    /**
     * Which speaker addresses are accepted: any {@code AddressCheck} accepts but this service's own, on port 1400.
     *
     * @param addresses the address check, whose own address the link sets
     * @return the policy
     */
    @Bean
    SpeakerEndpointPolicy speakerEndpointPolicy(SpeakerAddresses addresses) {
        return addresses.policy();
    }

    /**
     * How the radio relay reaches the network: its listening port and its connections to the stations.
     *
     * @return the real network
     */
    @Bean
    RelayNetwork relayNetwork() {
        return new RelayNetwork(InetSocketAddress::new, OutsideTlsChannel::certificateFetchesAreOff,
            StreamingUpstream::production);
    }

    /**
     * The SSDP socket, bound to the fixed {@code ssdp-port} on the interface that reaches the speakers: the
     * {@code advertise-ip} if set, else the route to the SSDP group, else every interface.
     *
     * @param settings the owner's validated configuration
     * @param link the link settings, whose route finds the interface
     * @return the channel
     */
    @Bean
    SsdpChannel ssdpChannel(SonosSettings settings, LinkSettings link) {
        return channel(settings, link.route(), new InetSocketAddress(InetAddress.ofLiteral(SSDP_GROUP),
            SSDP_PORT));
    }

    SsdpChannel channel(SonosSettings settings, LocalAddress.Route route, InetSocketAddress target) {
        InetAddress bind = settings.advertiseIp()
            .or(() -> route.sourceFor(InetAddress.ofLiteral(SSDP_GROUP)))
            .orElseGet(() -> new InetSocketAddress(0).getAddress());
        try {
            return new MulticastSsdpChannel(bind, settings.ssdpPort(), target);
        } catch (IOException e) {
            throw new UncheckedIOException("sonos.ssdp-port " + settings.ssdpPort() + " could not be opened", e);
        }
    }
}
