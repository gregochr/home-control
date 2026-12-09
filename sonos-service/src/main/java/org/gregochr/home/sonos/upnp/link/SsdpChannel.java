package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;
import java.net.InetAddress;
import java.util.Optional;
import org.gregochr.home.platform.core.time.Deadline;

/** Sends SSDP searches and receives replies: the seam between discovery and the multicast socket. */
public interface SsdpChannel extends AutoCloseable {

    /**
     * One datagram that arrived.
     *
     * @param source the address it came from
     * @param text the datagram's bytes as text
     */
    record Packet(InetAddress source, String text) {
    }

    /**
     * Sends a datagram to the search target.
     *
     * @param datagram the bytes to send
     * @throws IOException if the send failed
     */
    void send(byte[] datagram) throws IOException;

    /**
     * Waits for the next datagram, until a deadline on the monotonic ticker. It may return empty a little before the
     * deadline (the caller asks again); it never waits past it by more than the granularity of the socket timeout.
     *
     * @param until the latest moment to wait
     * @return the datagram, or empty when the deadline has passed or the channel's wait cap (10 s) elapsed first
     * @throws IOException if the receive failed
     * @throws InterruptedException if the thread is interrupted
     */
    Optional<Packet> receive(Deadline until) throws IOException, InterruptedException;

    @Override
    void close();
}
