package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;

/**
 * What the NOTIFY checks need to know about a callback token: whose subscription it belongs to, where that
 * player is, which SID it holds (null while the SUBSCRIBE is still in flight), and whether the SID may still change
 * because a SUBSCRIBE or a renewal is in flight.
 *
 * @param key the player and service
 * @param address the address the subscription was made at
 * @param sid the subscription's SID, or null while it is {@code Subscribing}
 * @param pending whether a NOTIFY may carry a SID other than {@code sid}: a SUBSCRIBE or renewal is in flight
 */
record TokenInfo(LinkKey key, InetSocketAddress address, String sid, boolean pending) {

    /**
     * A subscription that is pending exactly when it has no SID yet.
     *
     * @param key the player and service
     * @param address the address the subscription was made at
     * @param sid the SID, or null while the SUBSCRIBE is in flight
     */
    TokenInfo(LinkKey key, InetSocketAddress address, String sid) {
        this(key, address, sid, sid == null);
    }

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
        return "TokenInfo[key=" + key + ", subscribing=" + subscribing() + ", pending=" + pending + "]";
    }
}
