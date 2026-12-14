package org.gregochr.home.sonos.upnp;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.time.Duration;

import org.gregochr.home.sonos.device.OutsideHost;

/**
 * How {@link OutsideArtFetcher} reaches an outside host, in two steps so the fetcher can close the socket at its
 * deadline even while a handshake is blocked: connect to a pinned address, then secure the socket for a host name.
 * Production is {@link OutsideTlsChannel}; a test over loopback HTTP uses a plain one.
 */
public interface OutsideChannel {

    /**
     * Connects to an address, by address and never by name.
     *
     * @param address the pinned address
     * @param timeout how long the connect may take
     * @return the connected socket
     * @throws IOException if the connect fails or times out
     */
    Socket connect(InetAddress address, Duration timeout) throws IOException;

    /**
     * Secures a connected socket for a host. The handshake is complete when this returns.
     *
     * @param connected the socket from {@link #connect}
     * @param host the host whose name the certificate must match
     * @return the socket to talk over
     * @throws IOException if the handshake fails, which includes a certificate for another name
     */
    Socket secure(Socket connected, OutsideHost host) throws IOException;
}
