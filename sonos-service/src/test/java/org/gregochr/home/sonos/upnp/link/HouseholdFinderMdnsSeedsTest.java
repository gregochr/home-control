package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * When the seeds are tried beside mDNS and SSDP, and what names the method: the claims are handed to the finder
 * directly, the speakers behind them are fake ones on loopback that answer over real TCP.
 */
class HouseholdFinderMdnsSeedsTest {

    private static final String DESCRIPTION = "/xml/device_description.xml";
    private static final Predicate<String> WANTED = FakeIds.HOUSEHOLD_1::equals;

    private FakeSpeaker home;
    private FakeSpeaker neighbour;
    private SpeakerClient client;

    @BeforeEach
    void start() {
        home = FakeSpeaker.start();
        neighbour = FakeSpeaker.start();
        client = new SpeakerClient(Ticker.system(), TestPatience.SOCKET, TestPatience.SOCKET, 1_000_000);
        answerAs(home, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        answerAs(neighbour, FakeIds.HOUSEHOLD_2, FakeIds.PLAYER_2);
    }

    @AfterEach
    void stop() {
        client.close();
        home.close();
        neighbour.close();
    }

    private static void answerAs(FakeSpeaker fake, String household, String player) {
        fake.answer("GetHouseholdID", SoapAnswers.response("GetHouseholdID", "DeviceProperties",
            "<CurrentHouseholdID>" + household + "</CurrentHouseholdID>"));
        fake.answer(FakeSpeaker.get(DESCRIPTION), Fixtures.text("device-description.xml")
            .replace(FakeIds.PLAYER_1, player));
    }

    private static SsdpReplies.Found claim(FakeSpeaker fake, int player, String household) {
        return new SsdpReplies.Found(FakeIds.player(player), household, fake.address());
    }

    private HouseholdFinder finder(Supplier<List<SsdpReplies.Found>> ssdp, Supplier<List<SsdpReplies.Found>> mdns,
                                   List<InetSocketAddress> seeds) {
        Set<Integer> ports = Set.of(home.address().getPort(), neighbour.address().getPort());
        SonosCalls calls = new SonosCalls(client, player -> Optional.empty(),
            new ZoneGroupStateParser(address -> true), new TransportStates());
        return FinderBuilder.over(calls).ssdp(ssdp).mdns(mdns).seeds(seeds)
            .policy(address -> ports.contains(address.getPort())).playersOverTcp().build();
    }

    private List<SsdpReplies.Found> homeByMdns() {
        return List.of(claim(home, 1, FakeIds.HOUSEHOLD_1));
    }

    private List<SsdpReplies.Found> neighbourByMdns() {
        return List.of(claim(neighbour, 2, FakeIds.HOUSEHOLD_2));
    }

    @Test
    void anMdnsClaimOfAnotherPlayerThanTheOneAtItsAddressIsNotConfirmedByTheFinderTheServiceBuilds() {
        SsdpReplies.Found impostor = claim(home, 3, FakeIds.HOUSEHOLD_1);

        HouseholdFinder.Result result = finder(List::of, () -> List.of(impostor), List.of()).find(List.of(), WANTED);

        assertThat(result.confirmed()).isEmpty();
        assertThat(result.method()).isEqualTo(Discovery.NONE);
    }

    @Test
    void aWantedHouseholdFoundByMdnsLeavesTheSeedsUntried() {
        HouseholdFinder.Result result = finder(List::of, this::homeByMdns, List.of(neighbour.address()))
            .find(List.of(), WANTED);

        assertThat(result.method()).isEqualTo(Discovery.MDNS);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::household).containsExactly(FakeIds.HOUSEHOLD_1);
    }

    @Test
    void aWantedHouseholdFoundBySsdpLeavesTheSeedsUntried() {
        HouseholdFinder.Result result = finder(this::homeByMdns, List::of, List.of(neighbour.address()))
            .find(List.of(), WANTED);

        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::household).containsExactly(FakeIds.HOUSEHOLD_1);
    }

    @Test
    void whenAskedToTryTheSeedsTooTheyAreTriedBesideAWantedMdnsFind() {
        HouseholdFinder.Result result = finder(List::of, this::homeByMdns, List.of(neighbour.address()))
            .find(List.of(), WANTED, true);

        assertThat(result.method()).isEqualTo(Discovery.MDNS);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::household)
            .containsExactlyInAnyOrder(FakeIds.HOUSEHOLD_1, FakeIds.HOUSEHOLD_2);
    }

    @Test
    void askedToTryTheSeedsTooButHavingNoneNothingIsProbed() {
        HouseholdFinder.Result result = finder(List::of, this::homeByMdns, List.of())
            .find(List.of(neighbour.address()), WANTED, true);

        assertThat(result.confirmed()).extracting(SsdpReplies.Found::household).containsExactly(FakeIds.HOUSEHOLD_1);
    }

    @Test
    void anUnwantedHouseholdFoundByMdnsLeavesTheSeedToFindTheWantedOne() {
        HouseholdFinder.Result result = finder(List::of, this::neighbourByMdns, List.of(home.address()))
            .find(List.of(), WANTED);

        assertThat(result.method()).isEqualTo(Discovery.SEED);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::household)
            .containsExactlyInAnyOrder(FakeIds.HOUSEHOLD_1, FakeIds.HOUSEHOLD_2);
    }

    @Test
    void nothingFoundByEitherMakesTheSeedTheMethod() {
        HouseholdFinder.Result result = finder(List::of, List::of, List.of(neighbour.address()))
            .find(List.of(), WANTED);

        assertThat(result.method()).isEqualTo(Discovery.SEED);
    }

    @Test
    void anUnwantedMdnsFindAndAnUnwantedSeedStillNameMdnsAsTheMethod() {
        HouseholdFinder.Result result = finder(List::of, this::neighbourByMdns, List.of(neighbour.address()))
            .find(List.of(), WANTED);

        assertThat(result.method()).isEqualTo(Discovery.MDNS);
    }

    @Test
    void anUnwantedSsdpFindAndAnUnwantedSeedStillNameSsdpAsTheMethod() {
        HouseholdFinder.Result result = finder(this::neighbourByMdns, List::of, List.of(neighbour.address()))
            .find(List.of(), WANTED);

        assertThat(result.method()).isEqualTo(Discovery.SSDP);
    }

    @Test
    void anUnwantedMdnsFindIsNotMistakenForNothingWhenTheSeedFindsAnotherUnwantedHousehold() {
        HouseholdFinder.Result result = finder(List::of, this::neighbourByMdns, List.of(neighbour.address()))
            .find(List.of(), FakeIds.HOUSEHOLD_1::equals);

        assertThat(result.method()).isNotEqualTo(Discovery.SEED);
    }

    private static SsdpReplies.Found claimOf(FakeSpeaker fake, int player, String household) {
        return new SsdpReplies.Found(FakeIds.player(player), household, fake.address());
    }

    @Test
    void anMdnsClaimOfAPlayerTheSpeakerAtThatAddressIsNotIsNotConfirmed() {
        HouseholdFinder.Result result = finder(List::of, () -> List.of(claimOf(neighbour, 1, FakeIds.HOUSEHOLD_2)),
            List.of()).find(List.of(), HouseholdFinderTest.ANY);

        assertThat(result.method()).isEqualTo(Discovery.NONE);
        assertThat(result.confirmed()).isEmpty();
    }

    @Test
    void anMdnsClaimOfThePlayerTheSpeakerIsIsConfirmed() {
        HouseholdFinder.Result result = finder(List::of, () -> List.of(claimOf(neighbour, 2, FakeIds.HOUSEHOLD_2)),
            List.of()).find(List.of(), HouseholdFinderTest.ANY);

        assertThat(result.method()).isEqualTo(Discovery.MDNS);
        assertThat(result.confirmed()).containsExactly(claimOf(neighbour, 2, FakeIds.HOUSEHOLD_2));
    }

    @Test
    void anImpostorThatAnswersAsTheWantedHouseholdAndItsOwnPlayerStillWinsByArrivalAlone() {
        answerAs(neighbour, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_2);

        HouseholdFinder.Result result = finder(List::of, () -> List.of(claimOf(neighbour, 2, FakeIds.HOUSEHOLD_1),
            claimOf(home, 1, FakeIds.HOUSEHOLD_1)), List.of()).find(List.of(), WANTED);

        assertThat(result.confirmed()).containsExactly(claimOf(neighbour, 2, FakeIds.HOUSEHOLD_1));
    }

    @Test
    void aConfirmedClaimAtALastKnownAddressIsPreferredToAnEarlierOneElsewhere() {
        answerAs(neighbour, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_2);

        HouseholdFinder.Result result = finder(List::of, () -> List.of(claimOf(neighbour, 2, FakeIds.HOUSEHOLD_1),
            claimOf(home, 1, FakeIds.HOUSEHOLD_1)), List.of()).find(List.of(home.address()), WANTED);

        assertThat(result.confirmed()).containsExactly(claimOf(home, 1, FakeIds.HOUSEHOLD_1));
    }

    @Test
    void aConfirmedClaimAtASeedAddressIsPreferredToAnEarlierOneElsewhere() {
        answerAs(neighbour, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_2);

        HouseholdFinder.Result result = finder(List::of, () -> List.of(claimOf(neighbour, 2, FakeIds.HOUSEHOLD_1),
            claimOf(home, 1, FakeIds.HOUSEHOLD_1)), List.of(home.address())).find(List.of(), WANTED);

        assertThat(result.confirmed()).contains(claimOf(home, 1, FakeIds.HOUSEHOLD_1))
            .doesNotContain(claimOf(neighbour, 2, FakeIds.HOUSEHOLD_1));
    }

    @Test
    void whenNoClaimIsAtAKnownAddressTheFirstOfAHouseholdStaysFirstAndLaterOnesAreLeftOut() {
        answerAs(neighbour, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_2);

        HouseholdFinder.Result result = finder(List::of, () -> List.of(claimOf(home, 1, FakeIds.HOUSEHOLD_1),
            claimOf(neighbour, 2, FakeIds.HOUSEHOLD_1)), List.of()).find(List.of(), WANTED);

        assertThat(result.confirmed()).containsExactly(claimOf(home, 1, FakeIds.HOUSEHOLD_1));
    }
}
