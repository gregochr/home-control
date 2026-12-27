package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeMdnsChannel;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.MdnsPacketBuilder;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The finder a link is built with: SSDP always, mDNS when the settings carry a channel source. The SSDP side never
 * advances the clock (its send fails at once), so the mDNS round alone moves the manual clock and the result is the
 * same on every schedule. The speaker is a fake one on loopback, so confirming is a real TCP exchange.
 */
class FindersTest {

    private static final InetAddress LOOPBACK = Ip.v4(127, 0, 0, 1);
    private static final String DESCRIPTION = "/xml/device_description.xml";

    private final ManualClock clock = new ManualClock();
    private final LinkClocks clocks = new LinkClocks(clock, clock.ticker());
    private final SpeakerClient client = new SpeakerClient(clock.ticker(), TestPatience.SOCKET, TestPatience.SOCKET,
        1_000_000);
    private final SonosCalls calls = new SonosCalls(client, player -> Optional.empty(),
        new ZoneGroupStateParser(address -> true), new TransportStates());
    private final SpeakerAddresses addresses = new SpeakerAddresses();
    private final FakeSsdpChannel quiet = new FakeSsdpChannel(clock).failSend(new IOException("no multicast"));

    @AfterEach
    void stop() {
        client.close();
    }

    private static LinkSettings settings(MdnsChannelSource mdns) {
        return new LinkSettings("", Optional.empty(), target -> Optional.empty(), new InetSocketAddress(LOOPBACK, 0),
            List.of(), TestTimings.normal(), TestPatience.SOCKET, Optional.ofNullable(mdns));
    }

    /** Every player a reply of a search named. */
    private final List<PlayerId> seen = new CopyOnWriteArrayList<>();

    private HouseholdFinder.Result find(LinkSettings settings) {
        return Finders.of(settings, clocks, quiet, calls, address -> true, addresses, seen::add)
            .find(List.of(), HouseholdFinderTest.ANY);
    }

    private static FakeSpeaker speakerAs(String player) {
        FakeSpeaker speaker = FakeSpeaker.start();
        speaker.answer("GetHouseholdID", SoapAnswers.response("GetHouseholdID", "DeviceProperties",
            "<CurrentHouseholdID>" + FakeIds.HOUSEHOLD_1 + "</CurrentHouseholdID>"));
        speaker.answer(FakeSpeaker.get(DESCRIPTION), Fixtures.text("device-description.xml")
            .replace(FakeIds.PLAYER_1, player));
        return speaker;
    }

    private FakeMdnsChannel heardFrom(FakeSpeaker speaker) {
        String location = "http://" + LOOPBACK.getHostAddress() + ":" + speaker.address().getPort() + DESCRIPTION;
        return new FakeMdnsChannel(clock).onNetwork(new AdvertisedSubnet.Prefix((Inet4Address) Ip.v4(127, 0, 0, 0), 8))
            .packet(Duration.ofMillis(100), new InetSocketAddress(LOOPBACK, 5353),
                MdnsPacketBuilder.speaker(FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, location));
    }

    @Test
    void withNoMdnsSourceTheFinderSearchesSsdpAloneAndNothingMentionsMdns() {
        try (LogCapture log = new LogCapture()) {
            HouseholdFinder.Result result = find(settings(null));

            assertThat(result.method()).isEqualTo(Discovery.NONE);
            assertThat(log.messages()).noneMatch(line -> line.contains("mDNS"));
        }
    }

    @Test
    void withASourceTheRoundOpensItsChannelOnTheLinksLocalAddressSendsThreeQueriesAndClosesIt() {
        FakeMdnsChannel channel = new FakeMdnsChannel(clock);
        List<InetAddress> openedFor = new ArrayList<>();
        addresses.own(Optional.of(LOOPBACK));

        find(settings(local -> {
            openedFor.add(local);
            return channel;
        }));

        assertThat(openedFor).containsExactly(LOOPBACK);
        assertThat(channel.sendOffsets()).containsExactly(Duration.ZERO, Duration.ofSeconds(1), Duration.ofSeconds(2));
        assertThat(channel.closed()).isTrue();
    }

    @Test
    void withNoAcceptedLocalAddressNoChannelIsOpenedAndTheRoundSaysSoOnceByClass() {
        List<InetAddress> openedFor = new ArrayList<>();
        try (LogCapture log = new LogCapture()) {
            find(settings(local -> {
                openedFor.add(local);
                return new FakeMdnsChannel(clock);
            }));

            assertThat(openedFor).isEmpty();
            assertThat(log.messages()).contains("mDNS search unavailable: IOException");
        }
    }

    @Test
    void anMdnsClaimTheSpeakerConfirmsIsFoundAndReportedAsMdns() {
        try (FakeSpeaker speaker = speakerAs(FakeIds.PLAYER_1)) {
            addresses.own(Optional.of(LOOPBACK));
            FakeMdnsChannel channel = heardFrom(speaker);

            HouseholdFinder.Result result = find(settings(local -> channel));

            assertThat(result.method()).isEqualTo(Discovery.MDNS);
            assertThat(result.confirmed()).containsExactly(
                new SsdpReplies.Found(FakeIds.player(1), FakeIds.HOUSEHOLD_1, speaker.address()));
            assertThat(channel.sendOffsets()).hasSize(3);
            assertThat(seen).containsExactly(FakeIds.player(1));
        }
    }

    @Test
    void anMdnsClaimOfAPlayerTheSpeakerIsNotIsNotConfirmed() {
        try (FakeSpeaker speaker = speakerAs(FakeIds.PLAYER_2)) {
            addresses.own(Optional.of(LOOPBACK));
            FakeMdnsChannel channel = heardFrom(speaker);

            HouseholdFinder.Result result = find(settings(local -> channel));

            assertThat(result.method()).isEqualTo(Discovery.NONE);
            assertThat(result.confirmed()).isEmpty();
            // A claim is a sign of life of the player it names, confirmed or not.
            assertThat(seen).containsExactly(FakeIds.player(1));
        }
    }

    @Test
    void anSsdpReplyNamesThePlayerItIsFrom() {
        FakeSsdpChannel channel = new FakeSsdpChannel(clock);
        channel.reply(Duration.ofMillis(100), LOOPBACK, Fixtures.text("ssdp/reply.txt")
            .replace("@LOCATION@", "http://" + LOOPBACK.getHostAddress() + ":1400" + DESCRIPTION)
            .replace("@PLAYER@", FakeIds.PLAYER_1).replace("@HOUSEHOLD@", FakeIds.HOUSEHOLD_1));

        Finders.of(settings(null), clocks, channel, calls, address -> true, addresses, seen::add)
            .find(List.of(), HouseholdFinderTest.ANY);

        assertThat(seen).containsExactly(FakeIds.player(1));
    }
}
