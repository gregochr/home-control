package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeMdnsChannel;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.MdnsPacketBuilder;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The finder a link is built with: SSDP always, mDNS when the settings carry a channel factory. */
class FindersTest {

    private final ManualClock clock = new ManualClock();
    private final LinkClocks clocks = new LinkClocks(clock, clock.ticker());
    private final SpeakerClient client = new SpeakerClient(Ticker.system(), TestPatience.SOCKET,
        TestPatience.SOCKET, 1_000_000);
    private final SonosCalls calls = new SonosCalls(client, player -> Optional.empty(),
        new ZoneGroupStateParser(address -> true), new TransportStates());

    @AfterEach
    void stop() {
        client.close();
    }

    private static LinkSettings settings(MdnsChannelFactory mdns) {
        return new LinkSettings("", Optional.empty(), target -> Optional.empty(),
            new InetSocketAddress(Ip.v4(127, 0, 0, 1), 0), List.of(), TestTimings.normal(), TestPatience.SOCKET, mdns);
    }

    @Test
    void withNoMdnsFactoryTheFinderSearchesSsdpAlone() {
        HouseholdFinder.Result result = Finders.of(settings(null), clocks, new FakeSsdpChannel(clock), calls,
            address -> true).find(List.of(), HouseholdFinderTest.ANY);

        assertThat(result.method()).isEqualTo(Discovery.NONE);
    }

    @Test
    void withAnMdnsFactoryTheFinderOpensAndClosesAChannelForTheRound() {
        FakeMdnsChannel channel = new FakeMdnsChannel(clock);

        Finders.of(settings(() -> channel), clocks, new FakeSsdpChannel(clock), calls, address -> true)
            .find(List.of(), HouseholdFinderTest.ANY);

        assertThat(channel.closed()).isTrue();
        assertThat(channel.sendOffsets()).isNotEmpty();
    }

    @Test
    void anMdnsClaimIsHandedToTheFinderToBeConfirmed() {
        try (LogCapture log = new LogCapture()) {
            String location = "http://" + Ip.v4(127, 0, 0, 1).getHostAddress() + ":1400/xml/device_description.xml";
            FakeMdnsChannel channel = new FakeMdnsChannel(clock)
                .onNetwork(new AdvertisedSubnet.Prefix((Inet4Address) Ip.v4(127, 0, 0, 0), 8))
                .packet(Duration.ofMillis(100), new InetSocketAddress(Ip.v4(127, 0, 0, 1), 5353),
                    MdnsPacketBuilder.speaker(FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, location));
            FakeSsdpChannel quiet = new FakeSsdpChannel(clock).failSend(new IOException("no multicast"));

            Finders.of(settings(() -> channel), clocks, quiet, calls, address -> true)
                .find(List.of(), HouseholdFinderTest.ANY);

            assertThat(log.messages())
                .anyMatch(line -> line.startsWith("Discovery claims were not confirmed asked=1 "));
            assertThat(log.messages()).noneMatch(line -> line.contains("mDNS") && line.contains("fail"));
        }
    }

    @Test
    void withNoMdnsFactoryNoMdnsSearchIsTriedAndNothingFailsQuietly() {
        try (LogCapture log = new LogCapture()) {
            Finders.of(settings(null), clocks, new FakeSsdpChannel(clock), calls, address -> true)
                .find(List.of(), HouseholdFinderTest.ANY);

            assertThat(log.messages()).noneMatch(line -> line.contains("mDNS"));
        }
    }
}
