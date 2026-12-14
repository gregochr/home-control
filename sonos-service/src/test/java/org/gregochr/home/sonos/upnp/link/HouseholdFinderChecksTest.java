package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The two rules that decide which confirmed claim is believed: an mDNS claim must be confirmed as the player it
 * names (an SSDP claim keeps its old, household-only confirmation), and a claim at a seed or last known address
 * beats an earlier one elsewhere. The speakers are scripted answers, not sockets.
 */
class HouseholdFinderChecksTest {

    private static final InetSocketAddress A = new InetSocketAddress(Ip.doc(1), 1400);
    private static final InetSocketAddress B = new InetSocketAddress(Ip.doc(2), 1400);

    private final SpeakerClient client = new SpeakerClient(Ticker.system(), TestPatience.SOCKET,
        TestPatience.SOCKET, 1_000_000);
    private final SonosCalls calls = new SonosCalls(client, player -> Optional.empty(),
        new ZoneGroupStateParser(address -> true), new TransportStates());
    // Asked from the finder's confirm threads at once, so it must be safe to add to from several.
    private final List<InetSocketAddress> playerAsked = new CopyOnWriteArrayList<>();

    @AfterEach
    void stop() {
        client.close();
    }

    private static SsdpReplies.Found claim(InetSocketAddress address, int player) {
        return new SsdpReplies.Found(FakeIds.player(player), FakeIds.HOUSEHOLD_1, address);
    }

    private Function<InetSocketAddress, Optional<PlayerId>> players(Map<InetSocketAddress, PlayerId> byAddress) {
        return address -> {
            playerAsked.add(address);
            return Optional.ofNullable(byAddress.get(address));
        };
    }

    private HouseholdFinder finder(List<SsdpReplies.Found> ssdp, List<SsdpReplies.Found> mdns,
                                   List<InetSocketAddress> seeds,
                                   Function<InetSocketAddress, Optional<PlayerId>> playerOf) {
        return new HouseholdFinder(() -> ssdp, () -> mdns, calls, seeds, address -> true, Ticker.system(),
            TestPatience.SOCKET, address -> Optional.of(FakeIds.HOUSEHOLD_1), playerOf);
    }

    private List<SsdpReplies.Found> found(HouseholdFinder finder, List<InetSocketAddress> lastKnown) {
        return finder.find(lastKnown, HouseholdFinderTest.ANY).confirmed();
    }

    @Test
    void anMdnsClaimWhoseAddressAnswersAsAnotherPlayerIsNotConfirmed() {
        HouseholdFinder finder = finder(List.of(), List.of(claim(A, 1)), List.of(),
            players(Map.of(A, FakeIds.player(2))));

        assertThat(found(finder, List.of())).isEmpty();
    }

    @Test
    void anMdnsClaimWhoseAddressAnswersWithNoPlayerIsNotConfirmed() {
        HouseholdFinder finder = finder(List.of(), List.of(claim(A, 1)), List.of(), players(Map.of()));

        assertThat(found(finder, List.of())).isEmpty();
    }

    @Test
    void anMdnsClaimWhoseAddressAnswersAsThePlayerItNamedIsConfirmed() {
        HouseholdFinder finder = finder(List.of(), List.of(claim(A, 1)), List.of(),
            players(Map.of(A, FakeIds.player(1))));

        assertThat(found(finder, List.of())).containsExactly(claim(A, 1));
    }

    @Test
    void anSsdpClaimNeedsOnlyTheHouseholdAndTheFinderNeverAsksWhichPlayerItAnswersAs() {
        HouseholdFinder finder = finder(List.of(claim(A, 1)), List.of(), List.of(),
            players(Map.of(A, FakeIds.player(2))));

        assertThat(found(finder, List.of())).containsExactly(claim(A, 1));
        assertThat(playerAsked).isEmpty();
    }

    @Test
    void thePlayerIsAskedOnlyOfTheAddressesAnMdnsClaimNamed() {
        HouseholdFinder finder = finder(List.of(claim(A, 1)), List.of(claim(B, 2)), List.of(),
            players(Map.of(A, FakeIds.player(1), B, FakeIds.player(2))));

        found(finder, List.of());

        assertThat(playerAsked).containsExactly(B);
    }

    @Test
    void withNoPlayerCheckAnMdnsClaimNeedsOnlyTheHousehold() {
        HouseholdFinder finder = new HouseholdFinder(List::of, () -> List.of(claim(A, 1)), calls, List.of(),
            address -> true, Ticker.system(), TestPatience.SOCKET, address -> Optional.of(FakeIds.HOUSEHOLD_1));

        assertThat(found(finder, List.of())).containsExactly(claim(A, 1));
    }

    private List<SsdpReplies.Found> chosen(List<InetSocketAddress> seeds, List<InetSocketAddress> lastKnown) {
        return found(finder(List.of(), List.of(claim(A, 1), claim(B, 2)), seeds,
            players(Map.of(A, FakeIds.player(1), B, FakeIds.player(2)))), lastKnown);
    }

    @Test
    void whenNeitherAddressIsKnownTheFirstClaimStays() {
        assertThat(chosen(List.of(), List.of())).containsExactly(claim(A, 1));
    }

    @Test
    void aLastKnownLaterClaimBeatsAnEarlierUnknownOne() {
        assertThat(chosen(List.of(), List.of(B))).containsExactly(claim(B, 2));
    }

    @Test
    void aSeededLaterClaimBeatsAnEarlierUnknownOne() {
        assertThat(chosen(List.of(B), List.of())).containsExactly(claim(B, 2));
    }

    @Test
    void anEarlierKnownClaimIsKeptWhenALaterOneIsNotKnown() {
        assertThat(chosen(List.of(), List.of(A))).containsExactly(claim(A, 1));
        assertThat(chosen(List.of(A), List.of())).containsExactly(claim(A, 1));
    }

    @Test
    void whenBothAreKnownTheFirstOfThemStays() {
        assertThat(chosen(List.of(), List.of(A, B))).containsExactly(claim(A, 1));
        assertThat(chosen(List.of(A), List.of(B))).containsExactly(claim(A, 1));
        assertThat(chosen(List.of(B), List.of(A))).containsExactly(claim(A, 1));
    }

    private HouseholdFinder.Result sameAddressFromBoth(Function<InetSocketAddress, Optional<PlayerId>> playerOf) {
        return finder(List.of(claim(A, 1)), List.of(claim(A, 1)), List.of(), playerOf)
            .find(List.of(), HouseholdFinderTest.ANY);
    }

    @Test
    void aPlayerCheckThatNeverFinishesLeavesTheSsdpClaimAtTheSameAddressConfirmed() {
        // What the budget does to a check still running: its task ends without a result, as when it is cancelled.
        HouseholdFinder.Result result = sameAddressFromBoth(address -> {
            throw new IllegalStateException("cancelled");
        });

        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).containsExactly(claim(A, 1));
    }

    @Test
    void aPlayerMismatchAtAnAddressBothSourcesNamedDropsOnlyTheMdnsClaim() {
        HouseholdFinder.Result result = sameAddressFromBoth(players(Map.of(A, FakeIds.player(2))));

        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).containsExactly(claim(A, 1));
    }

    @Test
    void aMatchingPlayerAtAnAddressBothSourcesNamedLeavesTheSsdpClaimTheOneReported() {
        HouseholdFinder.Result result = sameAddressFromBoth(players(Map.of(A, FakeIds.player(1))));

        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).containsExactly(claim(A, 1));
    }

    @Test
    void anAddressOnlyMdnsNamedWhosePlayerCheckFailsIsNotConfirmedAtAll() {
        HouseholdFinder.Result result = finder(List.of(), List.of(claim(A, 1)), List.of(), address -> {
            throw new IllegalStateException("cancelled");
        }).find(List.of(), HouseholdFinderTest.ANY);

        assertThat(result.method()).isEqualTo(Discovery.NONE);
        assertThat(result.confirmed()).isEmpty();
    }

    @Test
    void anAddressThatDoesNotAnswerWithAHouseholdIsNeverAskedWhichPlayerItIs() {
        HouseholdFinder finder = new HouseholdFinder(List::of, () -> List.of(claim(A, 1)), calls, List.of(),
            address -> true, Ticker.system(), TestPatience.SOCKET, address -> Optional.empty(),
            players(Map.of(A, FakeIds.player(1))));

        assertThat(found(finder, List.of())).isEmpty();
        assertThat(playerAsked).isEmpty();
    }
}
