package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.stream.Stream;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.ArtPath;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.ArtServer;
import org.gregochr.home.sonos.testing.ArtServer.Answer;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Images;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.upnp.ArtFetcher;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Every fetch rule of the art source, one row each. A refused fetch must make no request at all, which the art
 * server on 127.0.0.1 proves by recording none. The players' addresses are loopback so the real client can reach the
 * server; the rows that need another address never reach the network because the rule refuses them first.
 */
class LinkArtSourceTest {

    private static final PlayerId PLAYER = FakeIds.player(1);
    private static final ArtPath PATH = new ArtPath("/getaa?s=1");
    private static final AdvertisedSubnet.Prefix LOOPBACK_NET = new AdvertisedSubnet.Prefix(
        (Inet4Address) InetAddress.ofLiteral("127.0.0.1"), 8);

    private ArtServer server;
    private ArtFetcher fetcher;
    private final AtomicReference<Topology> topology = new AtomicReference<>();
    private final AtomicReference<AdvertisedSubnet.Prefix> prefix = new AtomicReference<>(LOOPBACK_NET);
    private final AtomicBoolean own = new AtomicBoolean();
    private SpeakerEndpointPolicy policy = address -> true;

    @BeforeEach
    void start() throws Exception {
        server = new ArtServer();
        fetcher = new ArtFetcher(Duration.ofSeconds(1), 1024 * 1024);
        server.answer(PATH.value(), Answer.ok("image/png", Images.png(10, 10)));
        playerAt("127.0.0.1", server.port());
    }

    @AfterEach
    void stop() {
        fetcher.close();
        server.close();
    }

    private void playerAt(String host, int port) {
        Player player = new Player(PLAYER, "Lounge", new InetSocketAddress(InetAddress.ofLiteral(host), port), 1);
        topology.set(new Topology(List.of(player), List.of(new Group(PLAYER, List.of(PLAYER))), List.of(), List.of(),
            1));
    }

    private LinkArtSource source() {
        return new LinkArtSource(() -> Optional.ofNullable(topology.get()), address -> policy.accepts(address),
            () -> Optional.ofNullable(prefix.get()), address -> own.get(), fetcher);
    }

    private ArtResult fetch() {
        return source().fetch(PLAYER, PATH, Deadline.after(Ticker.system(), TestPatience.NETWORK));
    }

    @Test
    void aPlayerInTheHouseholdOnTheSubnetIsFetched() {
        assertThat(fetch()).isEqualTo(new ArtResult.Image(ImageType.PNG, Images.png(10, 10)));
        assertThat(server.requests()).containsExactly(PATH.value());
    }

    @Test
    void aPlayerThatIsNotInTheHouseholdIsGoneAndNothingIsRequested() {
        topology.set(null);

        assertThat(fetch()).isEqualTo(new ArtResult.SourceGone());
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void aPlayerAbsentFromTheTopologyIsGone() {
        assertThat(source().fetch(FakeIds.player(2), PATH, Deadline.after(Ticker.system(), TestPatience.NETWORK)))
            .isEqualTo(new ArtResult.SourceGone());
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void anAddressTheEndpointPolicyRefusesIsNeverFetched() {
        policy = address -> false;

        assertThat(fetch()).isEqualTo(new ArtResult.Refused(ArtRefusal.ENDPOINT));
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void thePolicyIsAskedAboutTheSpeakersOwnAddressAndPort() {
        AtomicReference<InetSocketAddress> asked = new AtomicReference<>();
        policy = address -> {
            asked.set(address);
            return true;
        };

        fetch();

        assertThat(asked.get().getPort()).isEqualTo(server.port());
        assertThat(asked.get().getAddress().getHostAddress()).isEqualTo("127.0.0.1");
    }

    @Test
    void anAddressOffTheAdvertisedSubnetIsNeverFetched() {
        prefix.set(new AdvertisedSubnet.Prefix((Inet4Address) InetAddress.ofLiteral("192.0.2.1"), 24));

        assertThat(fetch()).isEqualTo(new ArtResult.Refused(ArtRefusal.SUBNET));
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void whenTheSubnetIsNotKnownNothingIsFetched() {
        prefix.set(null);

        assertThat(fetch()).isEqualTo(new ArtResult.Refused(ArtRefusal.SUBNET));
        assertThat(server.requests()).isEmpty();
    }

    static Stream<InetAddress> tailnetAddresses() {
        return Stream.of(Ip.v4(100, 64, 0, 1), Ip.v4(100, 100, 100, 100), Ip.v4(100, 127, 255, 254));
    }

    static Stream<InetAddress> justOutsideTheTailnet() {
        return Stream.of(Ip.v4(100, 63, 255, 255), Ip.v4(100, 128, 0, 0), Ip.v4(101, 64, 0, 1));
    }

    @ParameterizedTest
    @MethodSource("tailnetAddresses")
    void anAddressInTheTailnetRangeIsNeverFetchedEvenOnTheSubnet(InetAddress address) {
        prefix.set(new AdvertisedSubnet.Prefix((Inet4Address) Ip.v4(100, 64, 0, 1), 10));
        playerAt(address.getHostAddress(), 1400);

        assertThat(fetch()).isEqualTo(new ArtResult.Refused(ArtRefusal.TAILNET));
    }

    @ParameterizedTest
    @MethodSource("justOutsideTheTailnet")
    void anAddressJustOutsideTheTailnetRangeGetsPastTheTailnetRuleToTheNextOne(InetAddress address) {
        prefix.set(new AdvertisedSubnet.Prefix((Inet4Address) address, 8));
        playerAt(address.getHostAddress(), 1);
        own.set(true);

        assertThat(fetch()).isEqualTo(new ArtResult.Refused(ArtRefusal.OWN_ADDRESS));
    }

    @Test
    void theHostsOwnAddressIsNeverFetched() {
        own.set(true);

        assertThat(fetch()).isEqualTo(new ArtResult.Refused(ArtRefusal.OWN_ADDRESS));
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void aRedirectFromTheSpeakerIsRefusedAndTheTargetIsNeverRequested() throws Exception {
        try (ArtServer elsewhere = new ArtServer()) {
            server.answer(PATH.value(), Answer.redirect(302, "http://127.0.0.1:" + elsewhere.port() + "/x"));

            assertThat(fetch()).isEqualTo(new ArtResult.Refused(ArtRefusal.REDIRECT));
            assertThat(elsewhere.requests()).isEmpty();
        }
    }

    @Test
    void theRequestGoesToThePlayersAddressAndPortOnly() {
        fetch();

        assertThat(server.requests()).containsExactly("/getaa?s=1");
    }

    @Test
    void aPathAimedAtAnotherAuthorityIsRefusedByTheRecheck() {
        InetSocketAddress player = new InetSocketAddress(InetAddress.ofLiteral("127.0.0.1"), 1400);

        assertThat(LinkArtSource.target(player, "@evil.example/x")).isEmpty();
        assertThat(LinkArtSource.target(player, ".evil.example/x")).isEmpty();
        assertThat(LinkArtSource.target(player, "/..\\x")).isEmpty();
        assertThat(LinkArtSource.target(player, "/getaa?s=1")).contains(URI.create("http://127.0.0.1:1400/getaa?s=1"));
    }

    @Test
    void aDeadlineThatHasPassedSendsNothing() {
        assertThat(source().fetch(PLAYER, PATH, Deadline.after(Ticker.system(), Duration.ofSeconds(-1))))
            .isEqualTo(new ArtResult.TimedOut());
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void theAddressOfAPlayerIsReadFromTheCurrentTopology() {
        assertThat(source().address(PLAYER)).contains(new InetSocketAddress(InetAddress.ofLiteral("127.0.0.1"),
            server.port()));
        assertThat(source().address(FakeIds.player(2))).isEmpty();
        topology.set(null);
        assertThat(source().address(PLAYER)).isEmpty();
    }

    @Test
    void aUrlWhoseAuthorityWouldNotBeThePlayersIsRefusedForItsAuthorityAndNothingIsRequested() {
        InetSocketAddress player = new InetSocketAddress(InetAddress.ofLiteral("127.0.0.1"), server.port());

        ArtResult result = source().fetchOver(player, "@" + "evil.example/x", Deadline.after(Ticker.system(),
            TestPatience.NETWORK));

        assertThat(result).isEqualTo(new ArtResult.Refused(ArtRefusal.AUTHORITY));
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void anAddressThatIsNotResolvedIsRefusedAsAnEndpointEvenWhenThePolicyAcceptsEverything() {
        Player player = new Player(PLAYER, "Lounge", InetSocketAddress.createUnresolved("lounge.invalid", 1400), 1);
        topology.set(new Topology(List.of(player), List.of(new Group(PLAYER, List.of(PLAYER))), List.of(), List.of(),
            1));

        assertThat(fetch()).isEqualTo(new ArtResult.Refused(ArtRefusal.ENDPOINT));
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void onlyAnIpv4AddressCanBeInTheTailnet() {
        assertThat(LinkArtSource.inTailnet(Ip.v4(100, 64, 0, 1))).isTrue();
        assertThat(LinkArtSource.inTailnet(Ip.v4(100, 63, 0, 1))).isFalse();
        byte[] sixteen = new byte[16];
        sixteen[0] = 100;
        sixteen[1] = 64;
        assertThat(LinkArtSource.inTailnet(Ip.raw(sixteen))).isFalse();
    }

    @Test
    void aClosedSourceFetchesNothing() {
        LinkArtSource source = source();
        source.close();

        ArtResult result;
        try {
            result = source.fetch(PLAYER, PATH, Deadline.after(Ticker.system(), TestPatience.NETWORK));
        } catch (IllegalStateException e) {
            result = null;
        }

        assertThat(result).isNotInstanceOf(ArtResult.Image.class);
        assertThat(server.requests()).isEmpty();
    }
}
