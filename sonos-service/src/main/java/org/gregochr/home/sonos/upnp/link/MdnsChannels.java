package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Optional;

/**
 * Chooses where an mDNS search round listens (ADR-0031): the interface of the address the link would advertise,
 * which is the one {@link LocalAddress} accepts (PLAN 5.2). It is chosen again for each round, so a service that
 * started before its network was up finds the interface on a later round. When the choice fell back to no address
 * there is no interface to join on, and the round cannot open.
 */
public final class MdnsChannels {

    /** Opens a channel on an interface: the seam a test replaces so that nothing joins a real group. */
    @FunctionalInterface
    interface Opener {

        /**
         * Opens a channel.
         *
         * @param through the interface to join on
         * @param network the IPv4 network of the interface
         * @return the channel
         * @throws IOException if it cannot be opened
         */
        MdnsChannel open(NetworkInterface through, AdvertisedSubnet.Prefix network) throws IOException;
    }

    private MdnsChannels() {
    }

    /**
     * The production factory.
     *
     * @param advertiseIp the {@code advertise-ip}, if set
     * @param route finds the local address that reaches the speakers
     * @return a factory whose channel is bound to the mDNS group and port 5353
     */
    public static MdnsChannelFactory onTheLan(Optional<InetAddress> advertiseIp, LocalAddress.Route route) {
        return onTheLan(advertiseIp, route, InterfaceLookup.host(), MulticastMdnsChannel::open);
    }

    static MdnsChannelFactory onTheLan(Optional<InetAddress> advertiseIp, LocalAddress.Route route,
                                       InterfaceLookup lookup, Opener opener) {
        return () -> {
            LocalAddress.Choice choice = LocalAddress.choose(advertiseIp, Optional.empty(), route);
            if (!choice.accepted()) {
                throw new IOException("There is no local address to listen on: " + choice.reason());
            }
            NetworkInterface through = lookup.of(choice.address());
            Optional<AdvertisedSubnet.Prefix> network = AdvertisedSubnet.prefixOf(choice.address(), lookup);
            if (through == null || network.isEmpty()) {
                throw new IOException("No interface has the local address");
            }
            return opener.open(through, network.get());
        };
    }
}
