package org.gregochr.home.sonos.upnp;

import java.net.Inet4Address;
import java.net.InetAddress;

/**
 * The pure check on an address a speaker (or a message claiming to be one) names: the service only ever connects
 * to speakers, never to an address a message picked, so it refuses the ranges that are never a speaker on the LAN
 * (PLAN 5.2). The service's own address is checked where it is known, in step 4b.
 */
public final class AddressCheck {

    private static final int OCTET_MASK = 0xFF;
    private static final int LOOPBACK = 127;
    private static final int LINK_LOCAL_FIRST = 169;
    private static final int LINK_LOCAL_SECOND = 254;
    private static final int MULTICAST_FIRST = 224;
    private static final int MULTICAST_LAST = 239;

    private AddressCheck() {
    }

    /**
     * Tells whether an address could be a speaker's: an IPv4 address that is not in 0.0.0.0/8, loopback,
     * 169.254.0.0/16 (link-local), 224.0.0.0/4 (multicast) or the limited broadcast address.
     *
     * @param address the address
     * @return true if a speaker may have it
     */
    public static boolean isAcceptable(InetAddress address) {
        if (!(address instanceof Inet4Address)) {
            return false;
        }
        byte[] octets = address.getAddress();
        int first = octets[0] & OCTET_MASK;
        int second = octets[1] & OCTET_MASK;
        return first != 0
            && first != LOOPBACK
            && !(first == LINK_LOCAL_FIRST && second == LINK_LOCAL_SECOND)
            && !(first >= MULTICAST_FIRST && first <= MULTICAST_LAST)
            && !isBroadcast(octets);
    }

    private static boolean isBroadcast(byte[] octets) {
        for (byte octet : octets) {
            if ((octet & OCTET_MASK) != OCTET_MASK) {
                return false;
            }
        }
        return true;
    }
}
