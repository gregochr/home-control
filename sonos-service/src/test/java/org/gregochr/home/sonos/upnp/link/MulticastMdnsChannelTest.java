package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.MulticastChannel;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The production channel, covered with unicast on loopback, on port 0, with the group and interface as parameters and
 * the join replaced by a recording one: no test binds port 5353 or joins a real group. Real multicast is a hardware
 * check. The {@code @Timeout} on the tests that bind a real socket is a hang guard on the whole test, not a wait for
 * anything, so it is not patience and PIT does not shorten it.
 */
@Timeout(30)
class MulticastMdnsChannelTest {

    /** What the packet of {@code _sonos._tcp.local} must be: written out byte by byte, apart from the code. */
    private static final byte[] QUERY = {
        0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0,
        6, '_', 's', 'o', 'n', 'o', 's', 4, '_', 't', 'c', 'p', 5, 'l', 'o', 'c', 'a', 'l', 0,
        0, 12, 0, 1
    };

    private static final AdvertisedSubnet.Prefix NETWORK = new AdvertisedSubnet.Prefix((Inet4Address) Ip.doc(0), 24);

    private final LongSupplier ticker = Ticker.system();
    private final InetAddress loopback = Ip.v4(127, 0, 0, 1);
    private final InetAddress group = Ip.doc(251);

    /** What a join was asked for. */
    private record Join(MulticastChannel channel, InetAddress group, NetworkInterface network) {
    }

    private NetworkInterface loopbackInterface() throws IOException {
        return NetworkInterface.getByInetAddress(loopback);
    }

    private MulticastMdnsChannel open(InetSocketAddress target, List<Join> joins) throws IOException {
        return new MulticastMdnsChannel(new InetSocketAddress(loopback, 0), target, group, loopbackInterface(),
            NETWORK, (channel, address, network) -> {
                joins.add(new Join(channel, address, network));
                return null;
            });
    }

    private static void send(DatagramSocket from, int port, byte[] bytes) throws IOException {
        from.send(new DatagramPacket(bytes, bytes.length, Ip.v4(127, 0, 0, 1), port));
    }

    @Test
    void sendsExactlyTheFixedQueryToTheTarget() throws IOException {
        try (DatagramSocket responder = new DatagramSocket(0, loopback)) {
            responder.setSoTimeout((int) TestPatience.NETWORK.toMillis());
            MulticastMdnsChannel channel = open(new InetSocketAddress(loopback, responder.getLocalPort()),
                new ArrayList<>());
            try {
                channel.sendQuery();
                DatagramPacket received = new DatagramPacket(new byte[512], 512);
                responder.receive(received);

                assertThat(Arrays.copyOf(received.getData(), received.getLength())).isEqualTo(QUERY);
                assertThat(MdnsMessages.worthParsing(QUERY)).isFalse();
            } finally {
                channel.close();
            }
        }
    }

    @Test
    void joinsTheGroupOnTheInterfaceItWasGivenAndSendsBySameInterfaceWithAHopLimitOf255() throws IOException {
        List<Join> joins = new ArrayList<>();
        MulticastMdnsChannel channel = open(new InetSocketAddress(loopback, 9), joins);
        try {
            assertThat(joins).hasSize(1);
            assertThat(joins.get(0).group()).isEqualTo(group);
            assertThat(joins.get(0).network()).isEqualTo(loopbackInterface());
            assertThat(joins.get(0).channel().isOpen()).isTrue();
            assertThat(channel.outgoingInterface()).isEqualTo(loopbackInterface());
            assertThat(channel.hopLimit()).isEqualTo(255);
            assertThat(channel.network()).isEqualTo(NETWORK);
            assertThat(channel.localPort()).isPositive();
        } finally {
            channel.close();
        }
    }

    @Test
    void receivesADatagramWithItsSourceAddressAndPort() throws IOException {
        try (DatagramSocket responder = new DatagramSocket(0, loopback)) {
            MulticastMdnsChannel channel = open(new InetSocketAddress(loopback, 9), new ArrayList<>());
            try {
                send(responder, channel.localPort(), new byte[] {1, 2, 3});

                Optional<MdnsChannel.Packet> packet = channel.receive(Deadline.after(ticker, TestPatience.NETWORK));

                assertThat(packet).isPresent();
                assertThat(packet.get().bytes()).containsExactly(1, 2, 3);
                assertThat(packet.get().source()).isEqualTo(new InetSocketAddress(loopback,
                    responder.getLocalPort()));
            } finally {
                channel.close();
            }
        }
    }

    @Test
    void aDatagramOfNineThousandAndOneBytesIsSeenWhole() throws IOException {
        try (DatagramSocket responder = new DatagramSocket(0, loopback)) {
            MulticastMdnsChannel channel = open(new InetSocketAddress(loopback, 9), new ArrayList<>());
            try {
                byte[] big = new byte[9_001];
                Arrays.fill(big, (byte) 7);
                big[9_000] = 9;
                send(responder, channel.localPort(), big);

                Optional<MdnsChannel.Packet> packet = channel.receive(Deadline.after(ticker, TestPatience.NETWORK));

                assertThat(packet).isPresent();
                assertThat(packet.get().bytes()).isEqualTo(big);
            } finally {
                channel.close();
            }
        }
    }

    @Test
    void theQueryTheChannelSendsIsNotReceivedBackByItSoTheFirstDatagramIsTheMarker() throws IOException {
        try (DatagramSocket responder = new DatagramSocket(0, loopback)) {
            MulticastMdnsChannel channel = open(new InetSocketAddress(loopback, responder.getLocalPort()),
                new ArrayList<>());
            try {
                channel.sendQuery();
                // Whatever the send left behind would arrive before this marker, which is sent after it.
                send(responder, channel.localPort(), new byte[] {42});

                Optional<MdnsChannel.Packet> first = channel.receive(Deadline.after(ticker, TestPatience.SOCKET));

                assertThat(first).isPresent();
                assertThat(first.get().bytes()).containsExactly(42);
            } finally {
                channel.close();
            }
        }
    }

    @Test
    void aMomentThatHasPassedGivesEmptyAtOnce() throws IOException {
        MulticastMdnsChannel channel = open(new InetSocketAddress(loopback, 9), new ArrayList<>());
        try {
            assertThat(channel.receive(Deadline.after(ticker, Duration.ofSeconds(-1)))).isEmpty();
            assertThat(channel.receive(Deadline.after(ticker, Duration.ZERO))).isEmpty();
        } finally {
            channel.close();
        }
    }

    @Test
    void aMomentThatIsExactlyNowGivesEmptyAtOnceAndNeverWaitsWithNoTimeout() throws IOException {
        MulticastMdnsChannel channel = open(new InetSocketAddress(loopback, 9), new ArrayList<>());
        try {
            long frozen = 5_000L;

            assertThat(channel.receive(Deadline.at(() -> frozen, frozen))).isEmpty();
        } finally {
            channel.close();
        }
    }

    @Test
    void aClosedChannelCannotSend() throws IOException {
        MulticastMdnsChannel channel = open(new InetSocketAddress(loopback, 9), new ArrayList<>());
        channel.close();

        assertThatThrownBy(channel::sendQuery).isInstanceOf(ClosedChannelException.class);
    }

    @Test
    void aJoinThatFailsClosesTheChannelAndPassesTheFailureOn() throws IOException {
        AtomicReference<MulticastChannel> opened = new AtomicReference<>();
        NetworkInterface through = loopbackInterface();

        assertThatThrownBy(() -> new MulticastMdnsChannel(new InetSocketAddress(loopback, 0),
            new InetSocketAddress(loopback, 9), group, through, NETWORK, (channel, address, network) -> {
                opened.set(channel);
                throw new IOException("no such group");
            })).isInstanceOf(IOException.class).hasMessage("no such group");
        assertThat(opened.get().isOpen()).isFalse();
    }

    @Test
    void aJoinThatThrowsAtRuntimeClosesTheChannelToo() throws IOException {
        AtomicReference<MulticastChannel> opened = new AtomicReference<>();
        NetworkInterface through = loopbackInterface();

        assertThatThrownBy(() -> new MulticastMdnsChannel(new InetSocketAddress(loopback, 0),
            new InetSocketAddress(loopback, 9), group, through, NETWORK, (channel, address, network) -> {
                opened.set(channel);
                throw new IllegalStateException("not a group");
            })).isInstanceOf(IllegalStateException.class);
        assertThat(opened.get().isOpen()).isFalse();
    }

    @Test
    void anAddressThatIsNotThisHostsCannotBeBoundAndNothingIsJoined() throws IOException {
        List<Join> joins = new ArrayList<>();
        NetworkInterface through = loopbackInterface();

        assertThatThrownBy(() -> new MulticastMdnsChannel(new InetSocketAddress(Ip.doc(1), 0),
            new InetSocketAddress(loopback, 9), group, through, NETWORK, (channel, address, network) -> {
                joins.add(new Join(channel, address, network));
                return null;
            })).isInstanceOf(IOException.class);
        assertThat(joins).isEmpty();
    }

    @Test
    void aPacketCopiesItsBytesInAndOutAndPrintsNothingOfThem() {
        byte[] bytes = {1, 2, 3};
        MdnsChannel.Packet packet = new MdnsChannel.Packet(new InetSocketAddress(loopback, 5353), bytes);

        bytes[0] = 9;
        packet.bytes()[1] = 9;

        assertThat(packet.bytes()).containsExactly(1, 2, 3);
        assertThat(packet.toString()).isEqualTo("Packet[]");
    }

    @Test
    void theProductionWiringBindsAndSendsToTheMdnsGroupOnTheGivenPortAndJoinsItOnTheInterface() throws IOException {
        List<Join> joins = new ArrayList<>();

        // The wiring binds the address it is given, so a test hands it one it can bind: loopback, not the real group.
        InetSocketAddress given = new InetSocketAddress(loopback, 0);
        MulticastMdnsChannel channel = MulticastMdnsChannel.open(loopbackInterface(), NETWORK, given,
            (opened, address, network) -> {
                joins.add(new Join(opened, address, network));
                return null;
            });
        try {
            assertThat(channel.target()).isEqualTo(given);
            assertThat(joins).hasSize(1);
            assertThat(joins.get(0).group()).isEqualTo(loopback);
            assertThat(joins.get(0).network()).isEqualTo(loopbackInterface());
            assertThat(channel.network()).isEqualTo(NETWORK);
        } finally {
            channel.close();
        }
    }

    @Test
    void aFailureToCloseIsAttachedToTheFailureThatCausedItAndDoesNotReplaceIt() {
        IOException original = new IOException("join failed");
        IOException closing = new IOException("close failed");

        IOException given = MulticastMdnsChannel.closing(() -> {
            throw closing;
        }, original);

        assertThat(given).isSameAs(original);
        assertThat(given.getSuppressed()).containsExactly(closing);
        assertThat(MulticastMdnsChannel.closing(() -> { }, new IOException("x")).getSuppressed()).isEmpty();
    }

    @Test
    void twoPacketsOfTheSameSourceAndBytesAreEqualWhateverTheArrayInstance() {
        InetSocketAddress source = new InetSocketAddress(loopback, 5353);
        MdnsChannel.Packet packet = new MdnsChannel.Packet(source, new byte[] {1, 2, 3});

        assertThat(packet).isEqualTo(new MdnsChannel.Packet(source, new byte[] {1, 2, 3}))
            .hasSameHashCodeAs(new MdnsChannel.Packet(source, new byte[] {1, 2, 3}))
            .isNotEqualTo(new MdnsChannel.Packet(source, new byte[] {1, 2, 4}))
            .isNotEqualTo(new MdnsChannel.Packet(new InetSocketAddress(loopback, 5354), new byte[] {1, 2, 3}))
            .isNotEqualTo("Packet[]");
    }

    @Test
    void nothingArrivingBeforeAMomentOnTheTickerGivesEmpty() throws IOException {
        MulticastMdnsChannel channel = open(new InetSocketAddress(loopback, 9), new ArrayList<>());
        try {
            // A ticker that stands still: the moment is always a millisecond away, so the socket wait times out.
            assertThat(channel.receive(Deadline.at(() -> 0L, 1_000_000L))).isEmpty();
        } finally {
            channel.close();
        }
    }
}
