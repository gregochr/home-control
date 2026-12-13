package org.gregochr.home.sonos.upnp.link;

import java.io.Closeable;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.net.StandardProtocolFamily;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.nio.channels.MembershipKey;
import java.nio.channels.MulticastChannel;
import java.util.Arrays;
import java.util.Optional;
import org.gregochr.home.platform.core.time.Deadline;

/**
 * The production {@link MdnsChannel}, opened for one search round (ADR-0031): an IPv4 {@link DatagramChannel} with
 * {@code SO_REUSEADDR} (never {@code SO_REUSEPORT}, which on Linux needs the avahi daemon's own user and would split
 * its traffic), bound to the mDNS group address and port 5353 so that it hears only datagrams sent to the group and
 * never takes unicast meant for another service, and joined to the group on one interface. Searches leave by that
 * interface with a hop limit of 255 (RFC 6762 section 11). The port, the group and the interface are parameters, so
 * a test covers it with unicast on loopback; real multicast is a hardware check.
 *
 * <p>The only datagram it can send is the fixed query. Its receive buffer is {@value #BUFFER} bytes, so a datagram of
 * up to 9,000 bytes is seen whole (Java cuts a longer one without saying so).
 */
public final class MulticastMdnsChannel implements MdnsChannel {

    /** The mDNS port, which is always 5353. */
    public static final int PORT = 5353;
    /** The mDNS group address (RFC 6762's IPv4 group). */
    public static final String GROUP = "224.0.0.251";

    /** Joins a multicast group: the seam a test replaces so that no test joins a real group. */
    @FunctionalInterface
    public interface Joiner {

        /**
         * Joins a group on an interface.
         *
         * @param channel the channel
         * @param group the group's address
         * @param network the interface
         * @return the membership
         * @throws IOException if the join failed
         */
        MembershipKey join(MulticastChannel channel, InetAddress group, NetworkInterface network) throws IOException;
    }

    private static final int BUFFER = 9_216;
    private static final int HOP_LIMIT = 255;
    private static final long MAX_WAIT_MILLIS = 10_000;
    private static final long NANOS_PER_MILLI = 1_000_000;
    /**
     * ID 0, flags 0 (a query, the unicast-response bit clear), one question and no records: PTR, class IN, for
     * {@code _sonos._tcp.local}.
     */
    private static final byte[] QUERY = {
        0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0,
        6, '_', 's', 'o', 'n', 'o', 's', 4, '_', 't', 'c', 'p', 5, 'l', 'o', 'c', 'a', 'l', 0,
        0, 12, 0, 1
    };

    private final DatagramChannel channel;
    private final InetSocketAddress target;
    private final AdvertisedSubnet.Prefix network;

    /**
     * Opens, binds and joins the channel.
     *
     * @param bind where to bind: the group and {@value #PORT} in production
     * @param target where the query goes: the group and {@value #PORT} in production
     * @param group the group to join
     * @param through the interface to join on and to send by
     * @param network the IPv4 network of that interface, which sources must be inside
     * @param joiner joins the group
     * @throws IOException if the channel cannot be opened, bound or joined
     */
    public MulticastMdnsChannel(InetSocketAddress bind, InetSocketAddress target, InetAddress group,
                                NetworkInterface through, AdvertisedSubnet.Prefix network, Joiner joiner)
            throws IOException {
        this.target = target;
        this.network = network;
        this.channel = DatagramChannel.open(StandardProtocolFamily.INET);
        try {
            channel.setOption(StandardSocketOptions.SO_REUSEADDR, true);
            channel.bind(bind);
            channel.setOption(StandardSocketOptions.IP_MULTICAST_IF, through);
            channel.setOption(StandardSocketOptions.IP_MULTICAST_TTL, HOP_LIMIT);
            joiner.join(channel, group, through);
        } catch (IOException e) {
            throw closing(channel, e);
        } catch (RuntimeException e) {
            throw closing(channel, e);
        }
    }

    /**
     * Closes what failed to open and gives back the original failure, so a failure of the close is attached to it
     * and cannot replace it.
     *
     * @param what the channel to close
     * @param failure the failure that made it unusable
     * @param <E> the failure's type
     * @return the failure, with any failure of the close suppressed into it
     */
    static <E extends Exception> E closing(Closeable what, E failure) {
        try {
            what.close();
        } catch (IOException e) {
            failure.addSuppressed(e);
        }
        return failure;
    }

    /**
     * Opens the production channel: bound to the group and port 5353, joined on an interface.
     *
     * @param through the interface to join on and to send by
     * @param network the IPv4 network of that interface
     * @return the channel
     * @throws IOException if it cannot be opened, bound or joined
     */
    static MulticastMdnsChannel open(NetworkInterface through, AdvertisedSubnet.Prefix network) throws IOException {
        return open(through, network, PORT, MulticastChannel::join);
    }

    /**
     * Opens a channel bound to the mDNS group on a port, joined through a joiner: production's wiring of the group,
     * the port and the join, with the port and the join replaced by a test so that port 5353 is never bound.
     *
     * @param through the interface to join on and to send by
     * @param network the IPv4 network of that interface
     * @param port the port to bind and send to ({@value #PORT} in production)
     * @param joiner joins the group
     * @return the channel
     * @throws IOException if it cannot be opened, bound or joined
     */
    static MulticastMdnsChannel open(NetworkInterface through, AdvertisedSubnet.Prefix network, int port,
                                     Joiner joiner) throws IOException {
        InetSocketAddress group = new InetSocketAddress(InetAddress.ofLiteral(GROUP), port);
        return new MulticastMdnsChannel(group, group, group.getAddress(), through, network, joiner);
    }

    /**
     * Where the query is sent.
     *
     * @return the address
     */
    InetSocketAddress target() {
        return target;
    }

    /**
     * The local port the channel is bound to.
     *
     * @return the port
     * @throws IOException if the channel is closed
     */
    public int localPort() throws IOException {
        return ((InetSocketAddress) channel.getLocalAddress()).getPort();
    }

    /**
     * The interface searches leave by.
     *
     * @return the interface
     * @throws IOException if the channel is closed
     */
    public NetworkInterface outgoingInterface() throws IOException {
        return channel.getOption(StandardSocketOptions.IP_MULTICAST_IF);
    }

    /**
     * The hop limit of the searches.
     *
     * @return the limit
     * @throws IOException if the channel is closed
     */
    public int hopLimit() throws IOException {
        return channel.getOption(StandardSocketOptions.IP_MULTICAST_TTL);
    }

    @Override
    public void sendQuery() throws IOException {
        channel.send(ByteBuffer.wrap(QUERY), target);
    }

    @Override
    public Optional<Packet> receive(Deadline until) throws IOException {
        long nanos = until.remainingNanos();
        if (nanos <= 0) {
            return Optional.empty();
        }
        DatagramSocket socket = channel.socket();
        // Rounded up, so a remainder under a millisecond still waits (and 0 would mean forever to the socket).
        socket.setSoTimeout((int) Math.min(Math.ceilDiv(nanos, NANOS_PER_MILLI), MAX_WAIT_MILLIS));
        DatagramPacket packet = new DatagramPacket(new byte[BUFFER], BUFFER);
        try {
            socket.receive(packet);
        } catch (SocketTimeoutException e) {
            // Nothing arrived before the moment: the round decides what to do next.
            return Optional.empty();
        }
        return Optional.of(new Packet((InetSocketAddress) packet.getSocketAddress(),
            Arrays.copyOf(packet.getData(), packet.getLength())));
    }

    @Override
    public AdvertisedSubnet.Prefix network() {
        return network;
    }

    @Override
    public void close() {
        // The socket adaptor closes its channel, and unlike the channel it does not throw.
        channel.socket().close();
    }
}
