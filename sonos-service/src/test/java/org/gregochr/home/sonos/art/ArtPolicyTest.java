package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtPath;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.ArtShape;
import org.gregochr.home.sonos.device.ArtSource;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsidePath;
import org.gregochr.home.sonos.device.OutsideTarget;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Which speaker is asked for a piece of art, against the in-memory speakers. */
class ArtPolicyTest {

    private static final ArtShape.Target RELATIVE = ArtShape.parse("/getaa?s=1").orElseThrow();
    private static final ArtPath PATH = ArtShape.path("/getaa?s=1").orElseThrow();

    private final FakeSonos sonos = new FakeSonos();
    private ArtPolicy policy;
    private Topology topology;

    @BeforeEach
    void start() {
        policy = new ArtPolicy(sonos, sonos.art());
        topology = Topologies.of(1, Map.of(1, 1401, 2, 1402, 3, 1403), 1, 2, 3);
        sonos.publish(topology);
    }

    private static ArtShape.Target absolute(String authority) {
        return ArtShape.parse("http://" + authority + "/getaa?s=1").orElseThrow();
    }

    private static PlayerId lowestHashed(int... players) {
        PlayerId lowest = FakeIds.player(players[0]);
        for (int number : players) {
            PlayerId candidate = FakeIds.player(number);
            if (candidate.hashed().compareTo(lowest.hashed()) < 0) {
                lowest = candidate;
            }
        }
        return lowest;
    }

    @Test
    void anAuthorityEqualToAPlayersHostAndPortPicksThatPlayer() {
        assertThat(policy.choose(absolute("127.0.0.1:1402"), null, topology))
            .isEqualTo(new ArtPolicy.Chosen(FakeIds.player(2), PATH));
    }

    @Test
    void theSameHostOnAnotherPortMatchesNoPlayer() {
        assertThat(policy.choose(absolute("127.0.0.1:1499"), null, topology)).isInstanceOf(ArtPolicy.NoSource.class);
    }

    @Test
    void anAbsoluteUrlWithNoExplicitPortMatchesNoPlayer() {
        assertThat(policy.choose(absolute("127.0.0.1"), null, topology)).isInstanceOf(ArtPolicy.NoSource.class);
    }

    @Test
    void aPlayerWhoseAddressDoesNotResolveMatchesNothingAndIsNotAnError() {
        ArtSource unresolved = new ArtSource() {
            @Override
            public ArtResult fetch(PlayerId source, ArtPath path, Deadline deadline) {
                return new ArtResult.NotFound();
            }

            @Override
            public Optional<InetSocketAddress> address(PlayerId player) {
                return Optional.of(InetSocketAddress.createUnresolved("speaker.invalid", 1402));
            }
        };

        assertThat(new ArtPolicy(sonos, unresolved).choose(absolute("127.0.0.1:1402"), null, topology))
            .isInstanceOf(ArtPolicy.NoSource.class);
    }

    @Test
    void anAddressNoPlayerHasIsNoSource() {
        ArtShape.Target stranger = absolute("192.0.2.77:1400");

        assertThat(policy.choose(stranger, null, topology)).isInstanceOf(ArtPolicy.NoSource.class);
    }

    @Test
    void anAbsoluteUrlBeforeAnyTopologyIsNoSource() {
        assertThat(policy.choose(absolute("127.0.0.1:1402"), null, null)).isInstanceOf(ArtPolicy.NoSource.class);
    }

    @Test
    void anAbsoluteUrlNamingAnOfflinePlayerIsOfflineNotRedirectedToAnother() {
        sonos.statusOf(2, false, false);

        assertThat(policy.choose(absolute("127.0.0.1:1402"), null, topology)).isInstanceOf(ArtPolicy.Offline.class);
    }

    @Test
    void aRelativePathForARoomIsAskedOfItsCoordinator() {
        assertThat(policy.choose(RELATIVE, FakeIds.player(3), topology))
            .isEqualTo(new ArtPolicy.Chosen(FakeIds.player(3), PATH));
    }

    @Test
    void aRelativePathForARoomWhoseCoordinatorIsOfflineIsOffline() {
        sonos.statusOf(3, false, false);

        assertThat(policy.choose(RELATIVE, FakeIds.player(3), topology)).isInstanceOf(ArtPolicy.Offline.class);
    }

    @Test
    void aRelativePathForAFavouriteIsAskedOfTheLowestHashedOnlinePlayer() {
        assertThat(policy.choose(RELATIVE, null, topology))
            .isEqualTo(new ArtPolicy.Chosen(lowestHashed(1, 2, 3), PATH));
    }

    @Test
    void whenThatPlayerIsOfflineTheNextLowestIsAsked() {
        PlayerId lowest = lowestHashed(1, 2, 3);
        sonos.statusOf(FakeSonos.number(lowest), false, false);
        int[] rest = IntStream.rangeClosed(1, 3).filter(n -> n != FakeSonos.number(lowest))
            .toArray();

        assertThat(policy.choose(RELATIVE, null, topology)).isEqualTo(new ArtPolicy.Chosen(lowestHashed(rest), PATH));
    }

    @Test
    void withNoOnlinePlayerThereIsNobodyToAsk() {
        for (int number = 1; number <= 3; number++) {
            sonos.statusOf(number, false, false);
        }

        assertThat(policy.choose(RELATIVE, null, topology)).isInstanceOf(ArtPolicy.Offline.class);
    }

    @Test
    void withNoTopologyYetThereIsNobodyToAskForAFavourite() {
        assertThat(policy.choose(RELATIVE, null, null)).isInstanceOf(ArtPolicy.Offline.class);
    }

    @Test
    void anOutsideTargetIsFetchedFromItsHostWhateverTheCoordinatorOrTheTopology() {
        OutsideTarget named = new OutsideTarget(new OutsideHost("art.example.com"), new OutsidePath("/a.png"));
        ArtShape.Target outside = new ArtShape.Outside(named);

        assertThat(policy.choose(outside, null, topology)).isEqualTo(new ArtPolicy.Hosted(named));
        assertThat(policy.choose(outside, FakeIds.player(3), topology)).isEqualTo(new ArtPolicy.Hosted(named));
        assertThat(policy.choose(outside, null, null)).isEqualTo(new ArtPolicy.Hosted(named));
    }

    @Test
    void anOutsideTargetNeverChecksASpeakerSoItIsHostedWhenEverySpeakerIsOffline() {
        for (int number = 1; number <= 3; number++) {
            sonos.statusOf(number, false, false);
        }
        OutsideTarget named = new OutsideTarget(new OutsideHost("art.example.com"), new OutsidePath("/a.png"));

        assertThat(policy.choose(new ArtShape.Outside(named), FakeIds.player(1), topology))
            .isEqualTo(new ArtPolicy.Hosted(named));
    }
}
