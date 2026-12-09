package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.gregochr.home.platform.core.time.Deadline;

/**
 * The production {@link SsdpChannel}: a {@link MulticastSocket} bound to the chosen interface and to a fixed port
 * ({@code ssdp-port}, 1905), so the firewall can allow the replies. Its target and interface are parameters, so a
 * test covers it with unicast on loopback; a real multicast send is a hardware check (4e).
 */
public final class MulticastSsdpChannel implements SsdpChannel {

    private static final int BUFFER = 2048;
    private static final int TTL = 2;
    /** A search from a loopback interface can only be for this host, so it is given no hops at all. */
    private static final int LOCAL_TTL = 0;
    private static final long MAX_WAIT_MILLIS = 10_000;
    private static final long NANOS_PER_MILLI = 1_000_000;

    private final MulticastSocket socket;
    private final InetSocketAddress target;

    /**
     * Opens the socket.
     *
     * @param bindAddress the local address of the interface to use
     * @param port the local port, which replies come back to (0 for any)
     * @param target where searches go: the SSDP group in production
     * @throws IOException if the socket cannot be opened
     */
    public MulticastSsdpChannel(InetAddress bindAddress, int port, InetSocketAddress target) throws IOException {
        this.socket = new MulticastSocket(null);
        this.target = target;
        try {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(bindAddress, port));
            socket.setTimeToLive(bindAddress.isLoopbackAddress() ? LOCAL_TTL : TTL);
            if (target.getAddress().isMulticastAddress()) {
                socket.setInterface(bindAddress);
            }
        } catch (IOException e) {
            socket.close();
            throw e;
        }
    }

    /**
     * The local port the socket is bound to.
     *
     * @return the port
     */
    public int localPort() {
        return socket.getLocalPort();
    }

    /**
     * The multicast time to live of the searches: 0 on a loopback interface, so they stay on this host.
     *
     * @return the time to live
     * @throws IOException if the socket is closed
     */
    public int timeToLive() throws IOException {
        return socket.getTimeToLive();
    }

    /**
     * The address of the interface searches to a multicast group leave by.
     *
     * @return the interface address
     * @throws IOException if the socket is closed
     */
    public InetAddress outgoingInterface() throws IOException {
        return socket.getInterface();
    }

    @Override
    public void send(byte[] datagram) throws IOException {
        socket.send(new DatagramPacket(datagram, datagram.length, target));
    }

    @Override
    public Optional<Packet> receive(Deadline until) throws IOException {
        long nanos = until.remainingNanos();
        if (nanos <= 0) {
            return Optional.empty();
        }
        // Rounded up, so a remainder under a millisecond still waits (and 0 would mean forever to the socket).
        socket.setSoTimeout((int) Math.min(Math.ceilDiv(nanos, NANOS_PER_MILLI), MAX_WAIT_MILLIS));
        DatagramPacket packet = new DatagramPacket(new byte[BUFFER], BUFFER);
        try {
            socket.receive(packet);
        } catch (SocketTimeoutException e) {
            // Nothing arrived before the moment: the round decides what to do next.
            return Optional.empty();
        }
        return Optional.of(new Packet(packet.getAddress(),
            new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8)));
    }

    @Override
    public void close() {
        socket.close();
    }
}
