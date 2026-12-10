package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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

/**
 * One speaker reached at two addresses (an SSDP reply and a seed, two seeds) is one speaker in the result: found
 * once per player id, at the address SSDP heard it on, else at the first address probed.
 */
class HouseholdFinderDedupTest {

    private static final Predicate<String> ANY = household -> true;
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
        client = new SpeakerClient(Ticker.system(), TestPatience.NETWORK, TestPatience.NETWORK,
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
    void aSpeakerHeardOnSsdpAndAlsoProbedAsASeedIsFoundOnceAtItsSsdpAddress() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        answerAs(other, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        claim(speaker, FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        finder = finderWith(List.of(other.address()));

        HouseholdFinder.Result result = finder.find(List.of(), ANY, true);

        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).hasSize(1);
        assertThat(result.confirmed().get(0).id()).isEqualTo(FakeIds.player(1));
        assertThat(result.confirmed().get(0).address()).isEqualTo(speaker.address());
    }

    @Test
    void aSpeakerProbedAtTwoSeedAddressesIsFoundOnceAtTheFirstSeed() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        answerAs(other, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        finder = finderWith(List.of(other.address(), speaker.address()));

        HouseholdFinder.Result result = finder.find(List.of(), ANY);

        assertThat(result.method()).isEqualTo(Discovery.SEED);
        assertThat(result.confirmed()).hasSize(1);
        assertThat(result.confirmed().get(0).address()).isEqualTo(other.address());
    }

    @Test
    void aSpeakerAtASeedAndAtALastKnownAddressIsFoundOnceAtTheSeed() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        answerAs(other, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        finder = finderWith(List.of(speaker.address()));

        // Nothing wanted is answered by the seed, so the last known addresses are probed too.
        HouseholdFinder.Result result = finder.find(List.of(other.address()),
            household -> household.equals(FakeIds.HOUSEHOLD_2));

        assertThat(result.confirmed()).hasSize(1);
        assertThat(result.confirmed().get(0).address()).isEqualTo(speaker.address());
    }

    @Test
    void twoDifferentSpeakersAreBothKept() {
        answerAs(speaker, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_1);
        answerAs(other, FakeIds.HOUSEHOLD_1, FakeIds.PLAYER_2);
        claim(speaker, FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        finder = finderWith(List.of(other.address()));

        HouseholdFinder.Result result = finder.find(List.of(), ANY, true);

        assertThat(result.confirmed()).extracting(found -> found.id()).containsExactly(FakeIds.player(1),
            FakeIds.player(2));
    }
}
