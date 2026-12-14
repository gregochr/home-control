package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;
import java.net.InetAddress;

/**
 * Opens the channel of one mDNS search round on the interface that has the link's local address (ADR-0031). It is
 * given the address the link accepted for its own use, so mDNS listens on the interface the events are sent from.
 */
@FunctionalInterface
public interface MdnsChannelSource {

    /**
     * Opens, binds and joins a channel on the interface of an address.
     *
     * @param local the link's accepted local address
     * @return the channel, which the caller closes
     * @throws IOException if no interface has the address, or the channel cannot be opened
     */
    MdnsChannel open(InetAddress local) throws IOException;
}
