package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;

/** The production channel, covered with unicast on loopback; a real multicast send is a hardware check. */
class MulticastSsdpChannelTest {

    private final Clock clock = Clock.systemUTC();
    private final InetAddress loopback = InetAddress.getLoopbackAddress();

    @Test
    void sendsToTheTargetAndReceivesAReplyFromItsSource() throws IOException {
        try (DatagramSocket speaker = new DatagramSocket(0, loopback)) {
            speaker.setSoTimeout((int) TestPatience.NETWORK.toMillis());
            InetSocketAddress target = new InetSocketAddress(loopback, speaker.getLocalPort());
            MulticastSsdpChannel channel = new MulticastSsdpChannel(loopback, 0, target, clock);
            try {
                channel.send("hello".getBytes(StandardCharsets.US_ASCII));
                DatagramPacket received = new DatagramPacket(new byte[64], 64);
                speaker.receive(received);
                assertThat(new String(received.getData(), 0, received.getLength(), StandardCharsets.US_ASCII))
                    .isEqualTo("hello");
                byte[] answer = "reply".getBytes(StandardCharsets.UTF_8);
                speaker.send(new DatagramPacket(answer, answer.length, loopback, channel.localPort()));
                Optional<SsdpChannel.Packet> packet = channel.receive(clock.instant().plus(TestPatience.NETWORK));
                assertThat(packet).isPresent();
                assertThat(packet.get().text()).isEqualTo("reply");
                assertThat(packet.get().source()).isEqualTo(loopback);
            } finally {
                channel.close();
            }
        }
    }

    @Test
    void nothingArrivingBeforeTheMomentGivesEmpty() throws IOException {
        InetSocketAddress target = new InetSocketAddress(loopback, 9);
        MulticastSsdpChannel channel = new MulticastSsdpChannel(loopback, 0, target, clock);
        try {
            assertThat(channel.receive(clock.instant().plus(Duration.ofMillis(100)))).isEmpty();
        } finally {
            channel.close();
        }
    }

    @Test
    void aMomentThatHasPassedGivesEmptyAtOnce() throws IOException {
        InetSocketAddress target = new InetSocketAddress(loopback, 9);
        MulticastSsdpChannel channel = new MulticastSsdpChannel(loopback, 0, target, clock);
        try {
            assertThat(channel.receive(clock.instant().minus(Duration.ofSeconds(1)))).isEmpty();
            assertThat(channel.receive(clock.instant())).isEmpty();
        } finally {
            channel.close();
        }
    }

    @Test
    void anAddressThatIsNotThisHostsCannotBeBound() {
        InetSocketAddress target = new InetSocketAddress(loopback, 9);
        assertThatThrownBy(() -> new MulticastSsdpChannel(Ip.doc(1), 0, target, clock))
            .isInstanceOf(IOException.class);
    }

    @Test
    void aMulticastTargetSetsTheInterface() throws IOException {
        InetSocketAddress group = new InetSocketAddress(Ip.v4(239, 255, 255, 250), 1900);
        MulticastSsdpChannel channel = new MulticastSsdpChannel(loopback, 0, group, clock);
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
        MulticastSsdpChannel channel = new MulticastSsdpChannel(new InetSocketAddress(0).getAddress(), 0, target,
            clock);
        try {
            assertThat(channel.timeToLive()).isEqualTo(2);
        } finally {
            channel.close();
        }
    }
}
