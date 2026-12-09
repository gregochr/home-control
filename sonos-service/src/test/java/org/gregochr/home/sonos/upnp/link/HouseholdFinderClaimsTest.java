package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.function.Function;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** How SSDP claims, however many and however forged, are confirmed (the household is asked of each address). */
class HouseholdFinderClaimsTest {

    private static final int PORT = 1400;

    private final ManualClock clock = new ManualClock();
    private final FakeSsdpChannel channel = new FakeSsdpChannel(clock);
    private final SpeakerClient client =
        new SpeakerClient(Clock.systemUTC(), Ticker.system(), TestPatience.NETWORK, TestPatience.NETWORK,
            1_000_000);

    @AfterEach
    void stop() {
        client.close();
    }

    private void claim(InetAddress host, String player, String household, int offsetMillis) {
        String text = Fixtures.text("ssdp/reply.txt")
            .replace("@LOCATION@", "http://" + host.getHostAddress() + ":" + PORT + "/xml/device_description.xml")
            .replace("@PLAYER@", player).replace("@HOUSEHOLD@", household);
        channel.reply(Duration.ofMillis(offsetMillis), host, text);
    }

    private HouseholdFinder finder(Duration confirmTimeout, Function<InetSocketAddress, Optional<String>> answers) {
        SonosCalls calls = new SonosCalls(client, player -> Optional.empty(),
            new ZoneGroupStateParser(address -> true), new TransportStates());
        SsdpSearch search = new SsdpSearch(channel, clock.ticker(), address -> address.getPort() == PORT, 1,
            Duration.ofMillis(500), Duration.ofMillis(3500));
        return new HouseholdFinder(search, calls, List.of(), address -> true, Ticker.system(), confirmTimeout,
            answers);
    }

    @Test
    void aLateForgedClaimForTheSameHouseholdDoesNotDisplaceTheRealOne() {
        claim(Ip.doc(10), FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 100);
        claim(Ip.doc(11), FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_1, 3000);
        HouseholdFinder.Result result = finder(TestPatience.NETWORK, address -> Optional.of(FakeIds.HOUSEHOLD_1))
            .find(List.of(), HouseholdFinderTest.ANY);
        assertThat(result.method()).isEqualTo(Discovery.SSDP);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::id).containsExactly(FakeIds.player(1));
    }

    @Test
    void aForgedClaimBeforeTheRealOneIsPassedOverWhenItsHostDoesNotConfirmIt() {
        claim(Ip.doc(11), FakeIds.PLAYER_2, FakeIds.HOUSEHOLD_1, 100);
        claim(Ip.doc(10), FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 200);
        HouseholdFinder.Result result = finder(TestPatience.NETWORK,
            address -> address.getAddress().equals(Ip.doc(10)) ? Optional.of(FakeIds.HOUSEHOLD_1) : Optional.empty())
            .find(List.of(), HouseholdFinderTest.ANY);
        assertThat(result.confirmed()).extracting(SsdpReplies.Found::id).containsExactly(FakeIds.player(1));
    }

    @Test
    void sixtyFourClaimsNamingDeadHostsFinishWithinOneBudgetAndConfirmNothing() {
        for (int i = 1; i <= 64; i++) {
            claim(Ip.doc(i), FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1, 10 + i);
        }
        CountDownLatch never = new CountDownLatch(1);
        HouseholdFinder.Result result = finder(Duration.ofMillis(300), address -> {
            try {
                never.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Optional.empty();
        }).find(List.of(), HouseholdFinderTest.ANY);
        never.countDown();
        assertThat(result.method()).isEqualTo(Discovery.NONE);
        assertThat(result.confirmed()).isEmpty();
    }
}
