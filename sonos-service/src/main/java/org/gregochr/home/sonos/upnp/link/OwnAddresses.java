package org.gregochr.home.sonos.upnp.link;

import java.net.InetAddress;
import java.net.SocketException;

/** Says whether an address is one of this host's own. It is a seam, so a test scripts it. */
@FunctionalInterface
public interface OwnAddresses {

    /**
     * Tells whether an address belongs to one of the host's interfaces.
     *
     * @param address the address
     * @return true if it is the host's own; true too if that cannot be told, so the answer fails closed
     */
    boolean isOwn(InetAddress address);

    /**
     * The production check: the host's interfaces, asked each time, since an address can change.
     *
     * @param lookup finds the interface an address is bound to
     * @return the check
     */
    static OwnAddresses of(InterfaceLookup lookup) {
        return address -> {
            try {
                return lookup.of(address) != null;
            } catch (SocketException e) {
                // The interfaces cannot be read: treat the address as the host's own, so it is not fetched.
                return true;
            }
        };
    }
}
