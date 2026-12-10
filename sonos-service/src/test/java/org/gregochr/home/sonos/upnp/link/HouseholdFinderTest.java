package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.function.Predicate;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HouseholdFinderTest {

    static final Predicate<String> ANY = household -> true;
    private static final String DESCRIPTION = "/xml/device_description.xml";

    private final ManualClock clock = new ManualClock();
    private final InetAddress loopback = InetAddress.getLoopbackAddress();
    private FakeSpeaker speaker;
    private FakeSpeaker other;
    private SpeakerClient client;
    private FakeSsdpChannel channel;
    private HouseholdFinder finder;

    @BeforeEach
    void start() {
        speaker = FakeSpeaker.start();
        other = FakeSpeaker.start();
        // The SOAP client reads the real clock for its deadlines, so it is given one.
        client = new SpeakerClient(Clock.systemUTC(), Ticker.system(), TestPatience.NETWORK, TestPatience.NETWORK,
            1_000_000);
        channel = new FakeSsdpChannel(clock);
    }

    @AfterEach
    void stop() {
        client.close();
        speaker.close();
        other.close();
    }

    private HouseholdFinder finderWith(List<InetSocketAddress> seeds) {
        Set<Integer> ports = Set.of(speaker.address().getPort(), other.address().getPort());
        SonosCalls calls = new SonosCalls(client, player -> Optional.empty(),
            new ZoneGroupStateParser(address -> true), new TransportStates());
        SsdpSearch search = new SsdpSearch(channel, clock.ticker(), address -> ports.contains(address.getPort()), 3,
            Duration.ofMillis(500), Duration.ofMillis(3500));
        return new HouseholdFinder(search, calls, seeds, address -> ports.contains(address.getPort()),
            Ticker.system(), TestPatience.NETWORK);
    }

    private static void answerAs(FakeSpeaker fake, String household, String player) {
        fake.answer("GetHouseholdID", SoapAnswers.response("GetHouseholdID", "DeviceProperties",
            "<CurrentHouseholdID>" + household + "</CurrentHouseholdID>"));
        fake.answer(FakeSpeaker.get(DESCRIPTION), Fixtures.text("device-description.xml")
            .replace(FakeIds.PLAYER_1, player));
    }

    private void claim(FakeSpeaker fake, String player, String household, int offsetMillis) {
        String text = Fixtures.text("ssdp/reply.txt")
            .replace("@LOCATION@", "http://" + loopback.getHostAddress() + ":" + fake.address().getPort() + DESCRIPTION)
            .replace("@PLAYER@", player).replace("@HOUSEHOLD@", household);
        channel.reply(Duration.ofMillis(offsetMillis), loopback, text);
    }

    @Test
    void anSsdpClaimTheSpeakerConfirmsIsFound() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        claim(speaker, FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        finder = finderWith(List.of());
        HouseholdFinder.Result result = finder.find(List.of(), ANY);
        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).hasSize(1);
        assertThat(result.confirmed().get(0).id()).isEqualTo(FakeIds.player(1));
        assertThat(result.confirmed().get(0).address()).isEqualTo(speaker.address());
    }

    @Test
    void aForeignHouseholdThatSsdpConfirmsFirstDoesNotKeepTheSeedFromBeingTried() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        answerAs(other, FakeIds.HOUSEHOLD_2, FakeIds.PLAYER_2);
        claim(other, FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_2, 100);
        HouseholdFinder.Result result = finderWith(List.of(speaker.address()))
            .find(List.of(), FakeIds.HOUSEHOLD_1::equals);
        assertThat(result.method()).isEqualTo(Discovery.SEED);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::household)
            .containsExactlyInAnyOrder(FakeIds.HOUSEHOLD_2, FakeIds.HOUSEHOLD_1);
    }

    @Test
    void aForeignHouseholdThatSsdpConfirmsFirstDoesNotKeepTheLastKnownSpeakersFromBeingTried() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        answerAs(other, FakeIds.HOUSEHOLD_2, FakeIds.PLAYER_2);
        claim(other, FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_2, 100);
        HouseholdFinder.Result result = finderWith(List.of()).find(List.of(speaker.address()),
            FakeIds.HOUSEHOLD_1::equals);
        assertThat(result.method()).isEqualTo(Discovery.SEED);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::id)
            .containsExactlyInAnyOrder(FakeIds.player(2), FakeIds.player(1));
    }

    @Test
    void aSeedThatAnswersWithAForeignHouseholdDoesNotKeepTheLastKnownSpeakersFromBeingTried() {
        answerAs(speaker, FakeIds.HOUSEHOLD_2, FakeIds.PLAYER_1);
        answerAs(other, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_2);
        HouseholdFinder.Result result = finderWith(List.of(speaker.address())).find(List.of(other.address()),
            FakeIds.HOUSEHOLD_1::equals);
        assertThat(result.method()).isEqualTo(Discovery.SEED);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::household)
            .containsExactlyInAnyOrder(FakeIds.HOUSEHOLD_2, FakeIds.HOUSEHOLD_1);
    }

    @Test
    void whenNoWantedHouseholdIsFoundAnywhereTheForeignOnesSsdpConfirmedAreStillReturned() {
        answerAs(other, FakeIds.HOUSEHOLD_2, FakeIds.PLAYER_2);
        claim(other, FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_2, 100);
        HouseholdFinder.Result result = finderWith(List.of(speaker.address())).find(List.of(),
            FakeIds.HOUSEHOLD_1::equals);
        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::household).containsExactly(FakeIds.HOUSEHOLD_2);
        assertThat(speaker.requests()).isNotEmpty();
    }

    @Test
    void whenNoWantedHouseholdIsFoundAnywhereTheForeignOnesASeedConfirmedAreStillReturned() {
        answerAs(speaker, FakeIds.HOUSEHOLD_2, FakeIds.PLAYER_1);
        HouseholdFinder.Result result = finderWith(List.of(speaker.address())).find(List.of(),
            FakeIds.HOUSEHOLD_1::equals);
        assertThat(result.method()).isEqualTo(Discovery.SEED);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::household).containsExactly(FakeIds.HOUSEHOLD_2);
    }

    @Test
    void aWantedHouseholdThatSsdpConfirmsEndsTheSearchWithTheSeedsLeftAlone() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        answerAs(other, FakeIds.HOUSEHOLD_2, FakeIds.PLAYER_2);
        claim(speaker, FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        HouseholdFinder.Result result = finderWith(List.of(other.address())).find(List.of(),
            FakeIds.HOUSEHOLD_1::equals);
        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(other.requests()).isEmpty();
    }

    @Test
    void aSearchWithNothingToGoByProbesTheSeedsEvenWhenSsdpFoundAHousehold() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        answerAs(other, FakeIds.HOUSEHOLD_2, FakeIds.PLAYER_2);
        claim(other, FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_2, 100);
        HouseholdFinder.Result result = finderWith(List.of(speaker.address())).find(List.of(), ANY, true);
        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::household)
            .containsExactlyInAnyOrder(FakeIds.HOUSEHOLD_2, FakeIds.HOUSEHOLD_1);
    }

    @Test
    void aSearchWithNothingToGoByStopsAtSsdpWhenNoSeedIsConfigured() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        answerAs(other, FakeIds.HOUSEHOLD_2, FakeIds.PLAYER_2);
        claim(other, FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_2, 100);
        HouseholdFinder.Result result = finderWith(List.of()).find(List.of(speaker.address()), ANY, true);
        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::household).containsExactly(FakeIds.HOUSEHOLD_2);
        assertThat(speaker.requests()).isEmpty();
    }

    @Test
    void aSeedThatIsTheSpeakerSsdpFoundIsReturnedOnce() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        claim(speaker, FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        HouseholdFinder.Result result = finderWith(List.of(speaker.address())).find(List.of(), ANY, true);
        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).hasSize(1);
    }

    @Test
    void aSpoofedHouseholdClaimIsNotConfirmedWhileARealOneIs() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        answerAs(other, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_2);
        claim(speaker, FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        claim(other, FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_2, 200);
        HouseholdFinder.Result result = finderWith(List.of()).find(List.of(), ANY);
        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::household)
            .containsExactly(FakeIds.HOUSEHOLD_1);
    }

    @Test
    void anSsdpClaimTheSpeakerDoesNotAnswerIsNotConfirmed() {
        claim(speaker, FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        HouseholdFinder.Result result = finderWith(List.of()).find(List.of(), ANY);
        assertThat(result.method()).isEqualTo(Discovery.NONE);
        assertThat(result.confirmed()).isEmpty();
    }

    @Test
    void withNoSsdpASeedThatAnswersIsFound() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        HouseholdFinder.Result result = finderWith(List.of(speaker.address())).find(List.of(), ANY);
        assertThat(result.method()).isEqualTo(Discovery.SEED);
        assertThat(result.confirmed()).hasSize(1);
        assertThat(result.confirmed().get(0).id()).isEqualTo(FakeIds.player(1));
        assertThat(result.confirmed().get(0).household()).isEqualTo(FakeIds.HOUSEHOLD_1);
    }

    @Test
    void aSeedThePolicyRefusesIsNeverCalled() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        InetSocketAddress refused = new InetSocketAddress(loopback, 1);
        HouseholdFinder.Result result = finderWith(List.of(refused)).find(List.of(), ANY);
        assertThat(result.method()).isEqualTo(Discovery.NONE);
        assertThat(speaker.requests()).isEmpty();
    }

    @Test
    void aSeedWhoseDescriptionIsMissingIsNotFound() {
        speaker.answer("GetHouseholdID", Fixtures.text("soap/household-id.xml"));
        assertThat(finderWith(List.of(speaker.address())).find(List.of(), ANY).method()).isEqualTo(Discovery.NONE);
    }

    @Test
    void aSeedWhoseUdnIsNotAPlayerIsNotFound() {
        speaker.answer("GetHouseholdID", Fixtures.text("soap/household-id.xml"));
        speaker.answer(FakeSpeaker.get(DESCRIPTION), Fixtures.text("device-description.xml")
            .replace("uuid:" + FakeIds.PLAYER_1, "uuid:SOMETHING_ELSE"));
        assertThat(finderWith(List.of(speaker.address())).find(List.of(), ANY).method()).isEqualTo(Discovery.NONE);
    }

    @Test
    void aSeedWhoseUdnHasNoUuidPrefixIsNotFound() {
        speaker.answer("GetHouseholdID", Fixtures.text("soap/household-id.xml"));
        speaker.answer(FakeSpeaker.get(DESCRIPTION), Fixtures.text("device-description.xml")
            .replace("uuid:" + FakeIds.PLAYER_1, FakeIds.PLAYER_1));
        assertThat(finderWith(List.of(speaker.address())).find(List.of(), ANY).method()).isEqualTo(Discovery.NONE);
    }

    @Test
    void lastKnownAddressesAreTriedWhenSeedsFindNothing() {
        answerAs(other, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_2);
        HouseholdFinder.Result result = finderWith(List.of(speaker.address())).find(List.of(other.address()), ANY);
        assertThat(result.method()).isEqualTo(Discovery.SEED);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::id).containsExactly(FakeIds.player(2));
    }

    @Test
    void lastKnownAddressesAreNotTriedWhenASeedAnswers() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        answerAs(other, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_2);
        HouseholdFinder.Result result = finderWith(List.of(speaker.address())).find(List.of(other.address()), ANY);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::id).containsExactly(FakeIds.player(1));
        assertThat(other.requests()).isEmpty();
    }

    @Test
    void seedsAreNotTriedWhenSsdpConfirmsAnything() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        answerAs(other, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_2);
        claim(speaker, FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        HouseholdFinder.Result result = finderWith(List.of(other.address())).find(List.of(), ANY);
        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(other.requests()).isEmpty();
    }

    @Test
    void nothingAnywhereIsNone() {
        HouseholdFinder.Result result = finderWith(List.of()).find(List.of(), ANY);
        assertThat(result.method()).isEqualTo(Discovery.NONE);
        assertThat(result.confirmed()).isEmpty();
    }

    private HouseholdFinder finderRefusing(List<InetSocketAddress> seeds, FakeSpeaker refused) {
        SonosCalls calls = new SonosCalls(client, player -> Optional.empty(),
            new ZoneGroupStateParser(address -> true), new TransportStates());
        SsdpSearch search = new SsdpSearch(channel, clock.ticker(), address -> true, 3, Duration.ofMillis(500),
            Duration.ofMillis(3500));
        return new HouseholdFinder(search, calls, seeds, address -> address.getPort() != refused.address().getPort(),
            Ticker.system(), TestPatience.NETWORK);
    }

    private static boolean described(FakeSpeaker fake) {
        return fake.requests().stream().anyMatch(request -> request.method().equals("GET"));
    }

    @Test
    void theLastKnownSpeakersAreNotProbedWhenSsdpFoundAWantedHouseholdEvenIfTheSeedsWereProbedAndAreForeign() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        answerAs(other, FakeIds.HOUSEHOLD_2, FakeIds.PLAYER_2);
        claim(speaker, FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);

        HouseholdFinder.Result result = finderWith(List.of(other.address())).find(List.of(speaker.address()),
            FakeIds.HOUSEHOLD_1::equals, true);

        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::household)
            .containsExactlyInAnyOrder(FakeIds.HOUSEHOLD_1, FakeIds.HOUSEHOLD_2);
        assertThat(described(speaker)).isFalse();
        assertThat(described(other)).isTrue();
    }

    @Test
    void aSeedOfAForeignHouseholdAloneIsFoundBySeedWhenSsdpFoundNothing() {
        answerAs(other, FakeIds.HOUSEHOLD_2, FakeIds.PLAYER_2);

        HouseholdFinder.Result result = finderWith(List.of(other.address())).find(List.of(),
            FakeIds.HOUSEHOLD_1::equals);

        assertThat(result.method()).isEqualTo(Discovery.SEED);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::household).containsExactly(FakeIds.HOUSEHOLD_2);
    }

    @Test
    void anAddressThePolicyRefusesIsNeitherAskedForItsHouseholdNorItsDescription() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);

        HouseholdFinder.Result result = finderRefusing(List.of(speaker.address()), speaker).find(
            List.of(speaker.address()), ANY);

        assertThat(result.method()).isEqualTo(Discovery.NONE);
        assertThat(speaker.requests()).isEmpty();
    }

    @Test
    void aSeedThatDoesNotAnswerItsHouseholdIsNotAskedForItsDescription() {
        speaker.fail("GetHouseholdID", 500, "");
        speaker.answer(FakeSpeaker.get(DESCRIPTION), Fixtures.text("device-description.xml"));

        HouseholdFinder.Result result = finderWith(List.of(speaker.address())).find(List.of(), ANY);

        assertThat(result.method()).isEqualTo(Discovery.NONE);
        assertThat(described(speaker)).isFalse();
    }

    @Test
    void aUdnWhoseFirstFiveCharactersAreNotTheUuidPrefixIsNotAPlayerEvenIfTheRestWouldParse() {
        speaker.answer("GetHouseholdID", Fixtures.text("soap/household-id.xml"));
        speaker.answer(FakeSpeaker.get(DESCRIPTION), Fixtures.text("device-description.xml")
            .replace("uuid:" + FakeIds.PLAYER_1, "xxxxx" + FakeIds.PLAYER_1));

        assertThat(finderWith(List.of(speaker.address())).find(List.of(), ANY).method()).isEqualTo(Discovery.NONE);
    }

    @Test
    void aSearchThatIsInterruptedWhileConfirmingFindsNothingAndKeepsTheInterrupt() {
        claim(speaker, FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        Thread caller = Thread.currentThread();
        SonosCalls calls = new SonosCalls(client, player -> Optional.empty(),
            new ZoneGroupStateParser(address -> true), new TransportStates());
        SsdpSearch search = new SsdpSearch(channel, clock.ticker(), address -> true, 3, Duration.ofMillis(500),
            Duration.ofMillis(3500));
        HouseholdFinder interrupted = new HouseholdFinder(search, calls, List.of(), address -> true, Ticker.system(),
            TestPatience.NETWORK, address -> {
                // The answer never comes, so the caller is still waiting for it when its interrupt is noticed.
                caller.interrupt();
                try {
                    new CountDownLatch(1).await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return Optional.empty();
            });

        try {
            HouseholdFinder.Result result = interrupted.find(List.of(), ANY);

            assertThat(result.confirmed()).isEmpty();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }
}
