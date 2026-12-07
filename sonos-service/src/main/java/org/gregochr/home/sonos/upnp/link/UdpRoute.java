package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Optional;

/**
 * The production {@link LocalAddress.Route}: the source address the operating system picks for a UDP socket
 * connected to the target. Connecting a UDP socket sends nothing.
 */
public final class UdpRoute implements LocalAddress.Route {

    private static final int PORT = 1900;

    @Override
    public Optional<InetAddress> sourceFor(InetAddress target) {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.connect(new InetSocketAddress(target, PORT));
            return Optional.of(socket.getLocalAddress());
        } catch (IOException e) {
            // No route to the target: the choice reports it.
            return Optional.empty();
        }
    }
}
