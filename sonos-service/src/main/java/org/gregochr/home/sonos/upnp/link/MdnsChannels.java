package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.nio.channels.MulticastChannel;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Chooses where an mDNS search round listens (ADR-0031): the interface that has the address the link accepted for its
 * own use (the {@code advertise-ip}, or the route to a speaker; see {@link LocalAddress}), which the link gives each
 * round, so a service that started before its network was up finds the interface on a later round. With no accepted
 * address there is no interface to join on, and the round cannot open.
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

    private static final Logger LOG = LoggerFactory.getLogger(MdnsChannels.class);
    private static final int WARN_BELOW = 16;

    private MdnsChannels() {
    }

    /**
     * The production source.
     *
     * @param group the mDNS group address and port the channel is bound to and sends to
     * @return a source whose channel is bound to that group
     */
    public static MdnsChannelSource onTheLan(InetSocketAddress group) {
        return onTheLan(group, MulticastChannel::join);
    }

    static MdnsChannelSource onTheLan(InetSocketAddress group, MulticastMdnsChannel.Joiner joiner) {
        return onTheLan(InterfaceLookup.host(),
            (through, network) -> MulticastMdnsChannel.open(through, network, group, joiner));
    }

    static MdnsChannelSource onTheLan(InterfaceLookup lookup, Opener opener) {
        return onTheLan(lookup, AdvertisedSubnet::prefixOf, opener);
    }

    static MdnsChannelSource onTheLan(InterfaceLookup lookup,
                                      BiFunction<InetAddress, InterfaceLookup, Optional<AdvertisedSubnet.Prefix>>
                                          prefixes, Opener opener) {
        AtomicReference<InetAddress> warnedFor = new AtomicReference<>();
        return local -> {
            NetworkInterface through = lookup.of(local);
            Optional<AdvertisedSubnet.Prefix> network = prefixes.apply(local, address -> through);
            if (network.isEmpty()) {
                throw new IOException("No interface has the local address");
            }
            if (network.get().length() < WARN_BELOW && !local.equals(warnedFor.getAndSet(local))) {
                LOG.warn("The network mDNS listens on has a prefix of /{}, so its on-link check is almost vacuous",
                    network.get().length());
            }
            return opener.open(through, network.get());
        };
    }
}
