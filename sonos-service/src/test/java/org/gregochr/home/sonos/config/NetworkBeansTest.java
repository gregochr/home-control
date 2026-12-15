package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.room.SonosSettings;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.gregochr.home.sonos.upnp.link.LinkSettings;
import org.gregochr.home.sonos.upnp.link.LocalAddress;
import org.gregochr.home.sonos.upnp.link.MulticastSsdpChannel;
import org.gregochr.home.sonos.upnp.link.SpeakerAddresses;
import org.gregochr.home.sonos.upnp.link.SsdpChannel;
import org.junit.jupiter.api.Test;

/** The production network beans, built by hand: the settings they make and the socket they choose to bind. */
class NetworkBeansTest {

    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();
    private final NetworkBeans beans = new NetworkBeans();

    private static SonosSettings settings(String advertiseIp, int ssdpPort, List<String> seeds, String household) {
        return SonosSettings.parse(new SonosSettings.Raw(8781, 3456, ssdpPort, advertiseIp, seeds, household, 3, 60,
            Map.of(), "", Duration.ofMinutes(10), Map.of(), Map.of(), true, "224.0.0.251",
            new SonosSettings.Raw.Art("any", List.of())));
    }

    private static SonosSettings withMdns(boolean mdns) {
        return SonosSettings.parse(new SonosSettings.Raw(8781, 3456, 1905, "192.0.2.9", List.of(), "", 3, 60,
            Map.of(), "", Duration.ofMinutes(10), Map.of(), Map.of(), mdns, "224.0.0.251",
            new SonosSettings.Raw.Art("any", List.of())));
    }

    private static int freePort() throws IOException {
        try (DatagramSocket socket = new DatagramSocket(0, LOOPBACK)) {
            return socket.getLocalPort();
        }
    }

    @Test
    void theLinkSettingsCarryTheConfigurationAndTheSpeakerPortOnEverySeed() {
        LinkSettings link = beans.linkSettings(settings("192.0.2.9", 1905, List.of("192.0.2.20", "192.0.2.21"),
            "d7722d9b90c14d2f"));

        assertThat(link.householdPin()).isEqualTo("d7722d9b90c14d2f");
        assertThat(link.advertiseIp()).contains(InetAddress.ofLiteral("192.0.2.9"));
        assertThat(link.eventBind().getPort()).isEqualTo(3456);
        assertThat(link.seeds()).containsExactly(new InetSocketAddress("192.0.2.20", 1400),
            new InetSocketAddress("192.0.2.21", 1400));
        assertThat(link.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void theEndpointPolicyAcceptsASpeakerPortAndNothingElse() {
        SpeakerEndpointPolicy policy = beans.speakerEndpointPolicy(new SpeakerAddresses());

        assertThat(policy.accepts(new InetSocketAddress("192.0.2.20", 1400))).isTrue();
        assertThat(policy.accepts(new InetSocketAddress("192.0.2.20", 80))).isFalse();
    }

    @Test
    void theChannelBindsTheAdvertiseIpWhenItIsSetAndSendsToTheTarget() throws Exception {
        try (DatagramSocket speaker = new DatagramSocket(0, LOOPBACK)) {
            speaker.setSoTimeout((int) TestPatience.NETWORK.toMillis());
            LocalAddress.Route noRoute = target -> Optional.empty();
            SsdpChannel channel = beans.channel(settings("127.0.0.1", freePort(), List.of(), ""), noRoute,
                new InetSocketAddress(LOOPBACK, speaker.getLocalPort()));
            try {
                channel.send("hello".getBytes(StandardCharsets.US_ASCII));
                DatagramPacket received = new DatagramPacket(new byte[16], 16);
                speaker.receive(received);
                assertThat(new String(received.getData(), 0, received.getLength(), StandardCharsets.US_ASCII))
                    .isEqualTo("hello");
            } finally {
                channel.close();
            }
        }
    }

    @Test
    void theChannelBeanBindsTheConfiguredPortOnTheAdvertisedInterface() throws Exception {
        int port = freePort();
        SonosSettings settings = settings("127.0.0.1", port, List.of(), "");
        LinkSettings link = beans.linkSettings(settings);

        MulticastSsdpChannel channel = (MulticastSsdpChannel) beans.ssdpChannel(settings, link);
        try {
            assertThat(channel.localPort()).isEqualTo(port);
            assertThat(channel.outgoingInterface()).isEqualTo(LOOPBACK);
        } finally {
            channel.close();
        }
    }

    @Test
    void withoutAnAdvertiseIpTheRouteToTheGroupChoosesTheInterface() throws Exception {
        int port = freePort();
        LocalAddress.Route viaLoopback = target -> Optional.of(LOOPBACK);
        MulticastSsdpChannel channel = (MulticastSsdpChannel) beans.channel(settings("", port, List.of(), ""),
            viaLoopback, new InetSocketAddress(LOOPBACK, 9));
        try {
            assertThat(channel.localPort()).isEqualTo(port);
            assertThat(channel.timeToLive()).as("bound to loopback, so searches stay on this host").isZero();
        } finally {
            channel.close();
        }
    }

    @Test
    void withNeitherEveryInterfaceIsUsed() throws Exception {
        int port = freePort();
        LocalAddress.Route noRoute = target -> Optional.empty();
        MulticastSsdpChannel channel = (MulticastSsdpChannel) beans.channel(settings("", port, List.of(), ""),
            noRoute, new InetSocketAddress(LOOPBACK, 9));
        try {
            assertThat(channel.localPort()).isEqualTo(port);
            assertThat(channel.timeToLive()).as("bound to every interface, so searches leave this host").isPositive();
        } finally {
            channel.close();
        }
    }

    @Test
    void anAddressThatIsNotThisHostsFailsWithAMessageThatNamesThePort() {
        LocalAddress.Route noRoute = target -> Optional.empty();
        SonosSettings settings = settings("192.0.2.1", 1905, List.of(), "");

        assertThatThrownBy(() -> beans.channel(settings, noRoute, new InetSocketAddress(LOOPBACK, 9)))
            .isInstanceOf(UncheckedIOException.class).hasMessageContaining("sonos.ssdp-port 1905");
    }

    @Test
    void mdnsOnGivesTheLinkAFactoryForItsChannels() {
        assertThat(beans.linkSettings(withMdns(true)).mdnsChannels()).isPresent();
    }

    @Test
    void mdnsOffLeavesTheLinkWithNoFactory() {
        assertThat(beans.linkSettings(withMdns(false)).mdnsChannels()).isEmpty();
    }
}
