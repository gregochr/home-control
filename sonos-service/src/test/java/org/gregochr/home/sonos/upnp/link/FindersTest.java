package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Optional;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.testing.FakeMdnsChannel;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.Ip;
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
}
