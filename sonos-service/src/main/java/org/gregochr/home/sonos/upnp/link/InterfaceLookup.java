package org.gregochr.home.sonos.upnp.link;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;

/** Finds the host's network interface that has an address. It is a seam, so a test scripts a failure. */
@FunctionalInterface
public interface InterfaceLookup {

    /**
     * Finds the interface an address is bound to.
     *
     * @param address the address
     * @return the interface, or null if no interface of the host has the address
     * @throws SocketException if the host's interfaces cannot be read
     */
    NetworkInterface of(InetAddress address) throws SocketException;

    /**
     * The host's own interfaces.
     *
     * @return the lookup
     */
    static InterfaceLookup host() {
        return NetworkInterface::getByInetAddress;
    }
}
