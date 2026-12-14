package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;

/** Opens the channel of one mDNS search round. It is a factory, not a channel, because a round opens its own. */
@FunctionalInterface
public interface MdnsChannelFactory {

    /**
     * Opens, binds and joins a channel.
     *
     * @return the channel, which the caller closes
     * @throws IOException if it cannot be opened, or there is no interface to join on
     */
    MdnsChannel open() throws IOException;
}
