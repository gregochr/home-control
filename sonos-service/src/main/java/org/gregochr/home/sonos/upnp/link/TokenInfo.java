package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;

/**
 * What the NOTIFY checks need to know about a callback token: whose subscription it belongs to, where that
 * player is, and which SID it holds (null while the SUBSCRIBE is still in flight).
 *
 * @param key the player and service
 * @param address the address the subscription was made at
 * @param sid the subscription's SID, or null while it is {@code Subscribing}
 */
record TokenInfo(LinkKey key, InetSocketAddress address, String sid) {

    /**
     * Whether the SUBSCRIBE is still in flight.
     *
     * @return true if there is no SID yet
     */
    boolean subscribing() {
        return sid == null;
    }

    @Override
    public String toString() {
        return "TokenInfo[key=" + key + ", subscribing=" + subscribing() + "]";
    }
}
