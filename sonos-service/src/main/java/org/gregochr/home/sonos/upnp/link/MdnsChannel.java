package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.Optional;
import org.gregochr.home.platform.core.time.Deadline;

/**
 * Sends the one mDNS query and receives what the LAN multicasts back: the seam between discovery and the multicast
 * socket. A channel lives for one search round (ADR-0031), so what it queued between rounds can never be read.
 */
public interface MdnsChannel extends AutoCloseable {

    /**
     * One datagram that arrived. The channel is IPv4 only, so the source is an IPv4 address and a port.
     *
     * @param source where the datagram came from
     * @param bytes the datagram's bytes, never text: they are untrusted
     */
    record Packet(InetSocketAddress source, byte[] bytes) {

        /** Copies the bytes. */
        public Packet {
            bytes = bytes.clone();
        }

        /**
         * The datagram's bytes.
         *
         * @return a copy of them
         */
        @Override
        public byte[] bytes() {
            return bytes.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Packet packet && source.equals(packet.source)
                && Arrays.equals(bytes, packet.bytes);
        }

        @Override
        public int hashCode() {
            return 31 * source.hashCode() + Arrays.hashCode(bytes);
        }

        @Override
        public String toString() {
            return "Packet[]";
        }
    }

    /**
     * Sends the fixed query for {@code _sonos._tcp.local} to the mDNS group. It takes no payload: the service can
     * never send anything else, and so never a response.
     *
     * @throws IOException if the send failed
     */
    void sendQuery() throws IOException;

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

    /**
     * The IPv4 network of the interface the channel is joined on. A packet from outside it is not from this LAN.
     *
     * @return the network
     */
    AdvertisedSubnet.Prefix network();

    @Override
    void close();
}
