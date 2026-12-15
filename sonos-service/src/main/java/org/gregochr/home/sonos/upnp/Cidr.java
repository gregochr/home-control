package org.gregochr.home.sonos.upnp;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.Objects;

/** An address range: a network address and a prefix length, of either family. Pure and immutable. */
final class Cidr {

    private static final int BITS_PER_BYTE = 8;

    private final byte[] network;
    private final int bits;

    /**
     * Makes a range.
     *
     * @param network the network address; bits beyond the prefix are ignored
     * @param bits the prefix length, from 0 to the address size in bits
     */
    Cidr(InetAddress network, int bits) {
        this.network = Objects.requireNonNull(network, "network").getAddress();
        if (bits < 0 || bits > this.network.length * BITS_PER_BYTE) {
            throw new IllegalArgumentException("Prefix length out of range");
        }
        this.bits = bits;
    }

    /**
     * Reads {@code address/length}.
     *
     * @param text a literal address, a slash and a prefix length
     * @return the range
     */
    static Cidr of(String text) {
        int slash = text.indexOf('/');
        return new Cidr(InetAddress.ofLiteral(text.substring(0, slash)), Integer.parseInt(text.substring(slash + 1)));
    }

    /**
     * Tells whether an address is in the range. An address of the other family never is.
     *
     * @param address the address
     * @return true if the first {@code bits} bits are the range's
     */
    boolean contains(InetAddress address) {
        byte[] octets = address.getAddress();
        if (octets.length != network.length) {
            return false;
        }
        int whole = bits / BITS_PER_BYTE;
        if (Arrays.mismatch(octets, 0, whole, network, 0, whole) >= 0) {
            return false;
        }
        int rest = bits % BITS_PER_BYTE;
        if (rest == 0) {
            return true;
        }
        int mask = 0xFF << (BITS_PER_BYTE - rest) & 0xFF;
        return (octets[whole] & mask) == (network[whole] & mask);
    }
}
