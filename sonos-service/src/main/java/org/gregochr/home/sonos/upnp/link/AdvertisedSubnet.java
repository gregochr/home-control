package org.gregochr.home.sonos.upnp.link;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.SocketException;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Ticker;

/**
 * The subnet of the interface the service advertises its event callback on: the one network a speaker's art may be
 * fetched from. It is a seam, so a test scripts it; if no prefix is known, every art fetch is refused.
 */
@FunctionalInterface
public interface AdvertisedSubnet {

    /**
     * An IPv4 network.
     *
     * @param address an address on the network
     * @param length the prefix length, 0 to 32
     */
    record Prefix(Inet4Address address, int length) {

        private static final int ADDRESS_BITS = 32;
        private static final int OCTET_BITS = 8;
        private static final int OCTET_MASK = 0xFF;

        /**
         * Checks the parts.
         *
         * @throws NullPointerException if the address is null
         * @throws IllegalArgumentException if the length is not 0 to 32
         */
        public Prefix {
            Objects.requireNonNull(address, "address");
            if (length < 0 || length > ADDRESS_BITS) {
                throw new IllegalArgumentException("A prefix length is 0 to 32");
            }
        }

        /**
         * Tells whether an address is on this network.
         *
         * @param candidate the address
         * @return true for an IPv4 address inside the network, false for anything else
         */
        public boolean contains(InetAddress candidate) {
            if (!(candidate instanceof Inet4Address)) {
                return false;
            }
            int mask = length == 0 ? 0 : -1 << (ADDRESS_BITS - length);
            return (bits(address) & mask) == (bits(candidate) & mask);
        }

        private static int bits(InetAddress address) {
            int bits = 0;
            for (byte octet : address.getAddress()) {
                bits = (bits << OCTET_BITS) | (octet & OCTET_MASK);
            }
            return bits;
        }
    }

    /**
     * The subnet.
     *
     * @return the prefix, or empty if it is not known
     */
    Optional<Prefix> prefix();

    /**
     * The production seam: the prefix of the interface address that matches the advertise address, read from the
     * host's interfaces when the advertise address is first known, and read again if the address changes (the link may
     * choose another one later). No address, or none that an interface has, means no prefix. A prefix shorter than
     * /16 is used all the same, and one WARN for each advertise address says so, because it makes the subnet check
     * nearly vacuous (ADR-0030). An address no interface has is looked for again only every ten seconds.
     *
     * @param advertise the address the link advertises its callback on, empty until the link has chosen one
     * @param lookup finds the interface the address is bound to
     * @return the seam
     */
    static AdvertisedSubnet ofInterfaces(Supplier<Optional<InetAddress>> advertise, InterfaceLookup lookup) {
        return new InterfaceSubnet(advertise, address -> prefixOf(address, lookup), Ticker.system());
    }

    /**
     * Reads the prefix of the interface address that is the given address.
     *
     * @param advertise the advertise address
     * @param lookup finds the interface the address is bound to
     * @return the prefix, or empty if the address is not IPv4, no interface of the host has it, or the interfaces
     *     cannot be read
     */
    static Optional<Prefix> prefixOf(InetAddress advertise, InterfaceLookup lookup) {
        if (!(advertise instanceof Inet4Address own)) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(lookup.of(advertise)).stream()
                .flatMap(network -> network.getInterfaceAddresses().stream())
                .filter(candidate -> advertise.equals(candidate.getAddress()))
                .map(candidate -> new Prefix(own, candidate.getNetworkPrefixLength())).findFirst();
        } catch (SocketException e) {
            // The interfaces cannot be read: no prefix, so no fetch.
            return Optional.empty();
        }
    }
}
