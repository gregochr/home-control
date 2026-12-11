package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The production channel, covered with unicast on loopback; a real multicast send is a hardware check. The
 * {@code @Timeout(30)} on the tests that bind a real socket is a hang guard on the whole test, not a wait for
 * anything, so it is not patience and PIT does not shorten it.
 */
class MulticastSsdpChannelTest {

    private final LongSupplier ticker = Ticker.system();
    private final InetAddress loopback = InetAddress.getLoopbackAddress();

    @Test
    void sendsToTheTargetAndReceivesAReplyFromItsSource() throws IOException {
        try (DatagramSocket speaker = new DatagramSocket(0, loopback)) {
            speaker.setSoTimeout((int) TestPatience.NETWORK.toMillis());
            InetSocketAddress target = new InetSocketAddress(loopback, speaker.getLocalPort());
            MulticastSsdpChannel channel = new MulticastSsdpChannel(loopback, 0, target);
            try {
                channel.send("hello".getBytes(StandardCharsets.US_ASCII));
                DatagramPacket received = new DatagramPacket(new byte[64], 64);
                speaker.receive(received);
                assertThat(new String(received.getData(), 0, received.getLength(), StandardCharsets.US_ASCII))
                    .isEqualTo("hello");
                byte[] answer = "reply".getBytes(StandardCharsets.UTF_8);
                speaker.send(new DatagramPacket(answer, answer.length, loopback, channel.localPort()));
                Optional<SsdpChannel.Packet> packet = channel.receive(Deadline.after(ticker, TestPatience.NETWORK));
                assertThat(packet).isPresent();
                assertThat(packet.get().text()).isEqualTo("reply");
                assertThat(packet.get().source()).isEqualTo(loopback);
            } finally {
                channel.close();
            }
        }
    }

    @Test
    @Timeout(30)
    void anIpv4SenderIsReportedAsAnIpv4AddressWhateverFamilyTheSocketIsOpenFor() throws IOException {
        InetAddress ipv4Loopback = Ip.v4(127, 0, 0, 1);
        InetSocketAddress target = new InetSocketAddress(ipv4Loopback, 9);
        MulticastSsdpChannel channel = new MulticastSsdpChannel(ipv4Loopback, 0, target);
        try {
            reply(channel, ipv4Loopback);
            SsdpChannel.Packet packet = channel.receive(Deadline.after(ticker, TestPatience.NETWORK)).orElseThrow();
            assertThat(packet.source()).isInstanceOf(Inet4Address.class).isEqualTo(ipv4Loopback);
        } finally {
            channel.close();
        }
    }

    @Test
    void nothingArrivingBeforeTheMomentGivesEmpty() throws IOException {
        InetSocketAddress target = new InetSocketAddress(loopback, 9);
        MulticastSsdpChannel channel = new MulticastSsdpChannel(loopback, 0, target);
        try {
            assertThat(channel.receive(Deadline.after(ticker, Duration.ofMillis(100)))).isEmpty();
        } finally {
            channel.close();
        }
    }

    @Test
    void aMomentThatHasPassedGivesEmptyAtOnce() throws IOException {
        InetSocketAddress target = new InetSocketAddress(loopback, 9);
        MulticastSsdpChannel channel = new MulticastSsdpChannel(loopback, 0, target);
        try {
            assertThat(channel.receive(Deadline.after(ticker, Duration.ofSeconds(-1)))).isEmpty();
            assertThat(channel.receive(Deadline.after(ticker, Duration.ZERO))).isEmpty();
        } finally {
            channel.close();
        }
    }

    @Test
    void anAddressThatIsNotThisHostsCannotBeBound() {
        InetSocketAddress target = new InetSocketAddress(loopback, 9);
        assertThatThrownBy(() -> new MulticastSsdpChannel(Ip.doc(1), 0, target))
            .isInstanceOf(IOException.class);
    }

    @Test
    void aMulticastTargetSetsTheInterface() throws IOException {
        InetSocketAddress group = new InetSocketAddress(Ip.v4(239, 255, 255, 250), 1900);
        MulticastSsdpChannel channel = new MulticastSsdpChannel(loopback, 0, group);
        try {
            assertThat(channel.localPort()).isPositive();
            assertThat(channel.outgoingInterface()).isEqualTo(loopback);
            assertThat(channel.timeToLive()).isZero();
        } finally {
            channel.close();
        }
    }

    @Test
    void anInterfaceThatIsNotLoopbackKeepsTheNormalTimeToLive() throws IOException {
        InetSocketAddress target = new InetSocketAddress(loopback, 9);
        MulticastSsdpChannel channel = new MulticastSsdpChannel(new InetSocketAddress(0).getAddress(), 0, target);
        try {
            assertThat(channel.timeToLive()).isEqualTo(2);
        } finally {
            channel.close();
        }
    }

    /** A reply already waiting at the socket, so the channel answers from what it holds whatever the wait. */
    private static void reply(MulticastSsdpChannel channel, InetAddress loopback) throws IOException {
        try (DatagramSocket speaker = new DatagramSocket(0, loopback)) {
            byte[] answer = "reply".getBytes(StandardCharsets.UTF_8);
            speaker.send(new DatagramPacket(answer, answer.length, loopback, channel.localPort()));
        }
    }

    @Test
    @Timeout(30)
    void aDeadlineThatHasPassedNeverTouchesTheSocket() throws IOException {
        MulticastSsdpChannel channel = new MulticastSsdpChannel(loopback, 0, new InetSocketAddress(loopback, 9));
        ManualTicker still = new ManualTicker();
        channel.close();
        // A closed socket throws as soon as it is used, so a deadline with no time left that gets an answer at all got
        // it without the socket: exactly now (a socket timeout of 0 would wait for ever), and already past.
        assertThat(channel.receive(Deadline.after(still, Duration.ZERO))).isEmpty();
        assertThat(channel.receive(Deadline.after(still, Duration.ofNanos(-1)))).isEmpty();
        assertThatThrownBy(() -> channel.receive(Deadline.after(still, Duration.ofNanos(1))))
            .as("the control: with time left the closed socket is used and throws").isInstanceOf(IOException.class);
    }

    @Test
    @Timeout(30)
    void aRemainderUnderAMillisecondStillReadsWhatHasArrived() throws Exception {
        MulticastSsdpChannel channel = new MulticastSsdpChannel(loopback, 0, new InetSocketAddress(loopback, 9));
        try {
            reply(channel, loopback);
            // The ticker never moves, so one nanosecond is left for good: it rounds up to a whole millisecond.
            Deadline nearlyNow = Deadline.after(new ManualTicker(), Duration.ofNanos(1));
            assertThat(channel.receive(nearlyNow)).as("a wait of 1 ns is not rounded down to none").isPresent();
        } finally {
            channel.close();
        }
    }

    @Test
    @Timeout(30)
    void aRemainderUnderAMillisecondWithNothingArrivingGivesEmptyRatherThanWaitingForever() throws IOException {
        MulticastSsdpChannel channel = new MulticastSsdpChannel(loopback, 0, new InetSocketAddress(loopback, 9));
        try {
            assertThat(channel.receive(Deadline.after(new ManualTicker(), Duration.ofNanos(1)))).isEmpty();
        } finally {
            channel.close();
        }
    }

    @Test
    @Timeout(30)
    void aDeadlineFarAwayIsCappedBeforeItReachesTheSocket() throws Exception {
        MulticastSsdpChannel channel = new MulticastSsdpChannel(loopback, 0, new InetSocketAddress(loopback, 9));
        try {
            reply(channel, loopback);
            // Years of nanoseconds would overflow an int of milliseconds if they reached the socket's timeout.
            assertThat(channel.receive(Deadline.after(ticker, Duration.ofDays(365 * 100)))).isPresent();
        } finally {
            channel.close();
        }
    }
}
