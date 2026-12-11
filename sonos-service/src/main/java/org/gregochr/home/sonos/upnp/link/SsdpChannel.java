package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.gregochr.home.platform.core.time.Deadline;

/** Sends SSDP searches and receives replies: the seam between discovery and the multicast socket. */
public interface SsdpChannel extends AutoCloseable {

    /**
     * One datagram that arrived. A socket that is open for IPv6 as well as IPv4 (the JDK's default, whatever address
     * it is bound to) may report an IPv4 sender as an IPv4-mapped IPv6 address; the source is converted to the plain
     * IPv4 address here, where every packet is made, so nothing after this has to know.
     *
     * @param source the address it came from, as an {@link Inet4Address} when it is an IPv4 sender
     * @param text the datagram's bytes as text
     */
    record Packet(InetAddress source, String text) {

        private static final int MAPPED_PREFIX = 10;
        private static final int MAPPED_END = 12;
        private static final byte MAPPED_MARK = (byte) 0xFF;
        private static final int BYTE_MASK = 0xFF;

        /** Converts an IPv4-mapped IPv6 source to the IPv4 address it carries. */
        public Packet {
            source = unmapped(source);
        }

        private static InetAddress unmapped(InetAddress address) {
            if (!(address instanceof Inet6Address)) {
                return address;
            }
            byte[] bytes = address.getAddress();
            for (int i = 0; i < MAPPED_PREFIX; i++) {
                if (bytes[i] != 0) {
                    return address;
                }
            }
            if (bytes[MAPPED_PREFIX] != MAPPED_MARK || bytes[MAPPED_PREFIX + 1] != MAPPED_MARK) {
                return address;
            }
            // A dotted literal of the last four bytes: it has no checked exception, and four bytes always parse.
            return InetAddress.ofLiteral(IntStream.range(MAPPED_END, bytes.length)
                .mapToObj(i -> Integer.toString(bytes[i] & BYTE_MASK)).collect(Collectors.joining(".")));
        }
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
