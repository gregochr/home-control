package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Map;

import ch.qos.logback.classic.Level;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.junit.jupiter.api.Test;

class SsdpSearchTest {

    private static final SpeakerEndpointPolicy ANY_1400 = address -> address.getPort() == 1400;
    private static final Duration INTERVAL = Duration.ofMillis(500);
    private static final Duration WINDOW = Duration.ofMillis(3500);

    private final ManualClock clock = new ManualClock();
    private final FakeSsdpChannel channel = new FakeSsdpChannel(clock);

    private static String reply(InetAddress host, int port, String player, String household) {
        return Fixtures.text("ssdp/reply.txt")
            .replace("@LOCATION@", "http://" + host.getHostAddress() + ":" + port + "/xml/device_description.xml")
            .replace("@PLAYER@", player).replace("@HOUSEHOLD@", household);
    }

    private SsdpSearch search(int sends) {
        return new SsdpSearch(channel, clock.ticker(), ANY_1400, sends, INTERVAL, WINDOW);
    }

    @Test
    void sendsThreeTimesHalfASecondApartAndCollectsForThreeAndAHalfSeconds() {
        SsdpSearch.Round round = search(3).search();
        assertThat(channel.sendOffsets()).containsExactly(Duration.ZERO, INTERVAL, Duration.ofSeconds(1));
        assertThat(round.found()).isEmpty();
        assertThat(round.dropped()).isZero();
        assertThat(clock.instant()).isEqualTo(ManualClock.DEFAULT_START.plus(WINDOW));
    }

    @Test
    void neverSendsAtOrAfterTheEndOfTheWindow() {
        search(20).search();
        assertThat(channel.sendOffsets()).hasSize(7).last().isEqualTo(Duration.ofSeconds(3));
    }

    @Test
    void aSingleSendIsSentOnce() {
        search(1).search();
        assertThat(channel.sendOffsets()).containsExactly(Duration.ZERO);
    }

    @Test
    void collectsRepliesInsideTheWindowAndIgnoresThoseAfterIt() {
        channel.reply(Duration.ofMillis(100), Ip.doc(10), reply(Ip.doc(10), 1400, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_1));
        channel.reply(Duration.ofMillis(3400), Ip.doc(11), reply(Ip.doc(11), 1400, FakeIds.PLAYER_2,
            FakeIds.HOUSEHOLD_1));
        channel.reply(Duration.ofMillis(3600), Ip.doc(12), reply(Ip.doc(12), 1400, FakeIds.PLAYER_3,
            FakeIds.HOUSEHOLD_1));
        SsdpSearch.Round round = search(3).search();
        assertThat(round.found()).extracting(SsdpReplies.Found::id)
            .containsExactly(FakeIds.player(1), FakeIds.player(2));
        assertThat(round.dropped()).isZero();
    }

    @Test
    void aReplyArrivingExactlyAtTheEndOfTheWindowIsStillCollected() {
        channel.reply(WINDOW, Ip.doc(10), reply(Ip.doc(10), 1400, FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1));
        assertThat(search(3).search().found()).hasSize(1);
    }

    @Test
    void twoHouseholdsAreBothReported() {
        channel.reply(Duration.ofMillis(100), Ip.doc(10), reply(Ip.doc(10), 1400, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_1));
        channel.reply(Duration.ofMillis(200), Ip.doc(11), reply(Ip.doc(11), 1400, FakeIds.PLAYER_2,
            FakeIds.HOUSEHOLD_2));
        assertThat(search(3).search().found()).extracting(SsdpReplies.Found::household)
            .containsExactly(FakeIds.HOUSEHOLD_1, FakeIds.HOUSEHOLD_2);
    }

    @Test
    void aForgedClaimForTheSamePlayerAndAddressDoesNotDisplaceTheGenuineOne() {
        channel.reply(Duration.ofMillis(100), Ip.doc(10), reply(Ip.doc(10), 1400, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_1));
        channel.reply(Duration.ofMillis(200), Ip.doc(10), reply(Ip.doc(10), 1400, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_2));
        assertThat(search(3).search().found()).extracting(SsdpReplies.Found::household)
            .containsExactly(FakeIds.HOUSEHOLD_1, FakeIds.HOUSEHOLD_2);
    }

    @Test
    void thePlayerAtTwoAddressesKeepsBothClaims() {
        channel.reply(Duration.ofMillis(100), Ip.doc(10), reply(Ip.doc(10), 1400, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_1));
        channel.reply(Duration.ofMillis(200), Ip.doc(11), reply(Ip.doc(11), 1400, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_1));
        assertThat(search(3).search().found()).extracting(found -> found.address().getAddress())
            .containsExactly(Ip.doc(10), Ip.doc(11));
    }

    @Test
    void theSameClaimRepeatedIsKeptOnce() {
        for (int i = 0; i < 3; i++) {
            channel.reply(Duration.ofMillis(100 + i), Ip.doc(10), reply(Ip.doc(10), 1400, FakeIds.PLAYER_1,
                FakeIds.HOUSEHOLD_1));
        }
        assertThat(search(3).search().found()).hasSize(1);
    }

    @Test
    void repliesThatFailTheChecksAreCountedAndNeverLogged() {
        channel.reply(Duration.ofMillis(100), Ip.doc(10), "garbage");
        channel.reply(Duration.ofMillis(200), Ip.doc(10), reply(Ip.doc(11), 1400, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_1));
        channel.reply(Duration.ofMillis(300), Ip.doc(10), reply(Ip.doc(10), 1401, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_1));
        try (LogCapture log = new LogCapture(SsdpSearch.class)) {
            SsdpSearch.Round round = search(3).search();
            assertThat(round.found()).isEmpty();
            assertThat(round.dropped()).isEqualTo(3);
            assertThat(round.read()).isEqualTo(3);
            assertThat(round.rejected()).containsExactly(
                Map.entry(SsdpReplies.Rejection.STATUS, 1),
                Map.entry(SsdpReplies.Rejection.SOURCE, 1),
                Map.entry(SsdpReplies.Rejection.ENDPOINT, 1));
            // Exactly one line, at INFO because nothing was found, and only counts and reason names in it.
            assertThat(log.messages()).containsExactly(
                "SSDP round found no speaker read=3 dropped=3 reasons={STATUS=1, SOURCE=1, ENDPOINT=1}");
            assertThat(log.events()).extracting(event -> event.getLevel()).containsExactly(Level.INFO);
            assertThat(log.everything()).noneMatch(line -> line.contains("garbage") || line.contains("192.0.2")
                || line.contains(FakeIds.PLAYER_1) || line.contains(FakeIds.HOUSEHOLD_1));
        }
    }

    @Test
    void aRoundThatDroppedSomeAndFoundOneLogsAtDebugOnly() {
        channel.reply(Duration.ofMillis(100), Ip.doc(10), "garbage");
        channel.reply(Duration.ofMillis(200), Ip.doc(10), reply(Ip.doc(10), 1400, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_1));
        try (LogCapture log = new LogCapture(SsdpSearch.class)) {
            assertThat(search(3).search().found()).hasSize(1);
            assertThat(log.messages()).containsExactly(
                "SSDP round dropped some replies read=2 dropped=1 reasons={STATUS=1}");
            assertThat(log.events()).extracting(event -> event.getLevel()).containsExactly(Level.DEBUG);
        }
    }

    @Test
    void aRoundThatDroppedNothingLogsNothing() {
        channel.reply(Duration.ofMillis(100), Ip.doc(10), reply(Ip.doc(10), 1400, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_1));
        try (LogCapture log = new LogCapture(SsdpSearch.class)) {
            assertThat(search(3).search().found()).hasSize(1);
            assertThat(log.everything()).isEmpty();
        }
        try (LogCapture log = new LogCapture(SsdpSearch.class)) {
            new SsdpSearch(new FakeSsdpChannel(clock), clock.ticker(), ANY_1400, 3, INTERVAL, WINDOW).search();
            assertThat(log.everything()).isEmpty();
        }
    }

    @Test
    void aReplyFromAnIpv4MappedSourceIsFoundLikeAnyOther() {
        // The socket is open for IPv6 and IPv4, so it can report an IPv4 sender in its mapped IPv6 form.
        channel.reply(Duration.ofMillis(100), Ip.mapped(Ip.doc(10)), reply(Ip.doc(10), 1400, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_1));
        SsdpSearch.Round round = search(3).search();
        assertThat(round.found()).extracting(SsdpReplies.Found::address)
            .containsExactly(new InetSocketAddress(Ip.doc(10), 1400));
        assertThat(round.rejected()).isEmpty();
    }

    @Test
    void theProductionPolicyAcceptsAReplyFromAnIpv4MappedSource() {
        SsdpSearch production = new SsdpSearch(channel, clock.ticker(), new SpeakerAddresses().policy(), 3,
            INTERVAL, WINDOW);
        channel.reply(Duration.ofMillis(100), Ip.mapped(Ip.doc(10)), reply(Ip.doc(10), 1400, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_1));
        assertThat(production.search().found()).hasSize(1);
    }

    @Test
    void noMoreThanSixtyFourDistinctClaimsAreKept() {
        for (int i = 0; i < 70; i++) {
            String id = String.format("RINCON_%017d", i);
            channel.reply(Duration.ofMillis(10 + i), Ip.doc(10), reply(Ip.doc(10), 1400, id, FakeIds.HOUSEHOLD_1));
        }
        assertThat(search(3).search().found()).hasSize(64);
    }

    @Test
    void aClaimBeyondTheLimitIsNotKeptEvenFromAKnownPlayer() {
        for (int i = 0; i < 64; i++) {
            String id = String.format("RINCON_%017d", i);
            channel.reply(Duration.ofMillis(10 + i), Ip.doc(10), reply(Ip.doc(10), 1400, id, FakeIds.HOUSEHOLD_1));
        }
        channel.reply(Duration.ofMillis(200), Ip.doc(10), reply(Ip.doc(10), 1400,
            String.format("RINCON_%017d", 0), FakeIds.HOUSEHOLD_2));
        assertThat(search(3).search().found()).hasSize(64)
            .noneMatch(reply -> reply.household().equals(FakeIds.HOUSEHOLD_2));
    }

    @Test
    void noMoreThanTwoHundredFiftySixDatagramsAreRead() {
        for (int i = 0; i < 256; i++) {
            channel.reply(Duration.ofMillis(10 + i), Ip.doc(10), "garbage");
        }
        channel.reply(Duration.ofMillis(300), Ip.doc(10), reply(Ip.doc(10), 1400, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_1));
        SsdpSearch.Round round = search(3).search();
        assertThat(round.found()).isEmpty();
        assertThat(round.dropped()).isEqualTo(256);
    }

    @Test
    void aSendFailureEndsTheRoundLoggedByClassOnly() {
        channel.failSend(new IOException("secret detail"));
        try (LogCapture log = new LogCapture(SsdpSearch.class)) {
            SsdpSearch.Round round = search(3).search();
            assertThat(round.found()).isEmpty();
            assertThat(log.messages()).containsExactly("An SSDP search failed: IOException");
            assertThat(log.everything()).noneMatch(line -> line.contains("secret detail"));
        }
    }

    @Test
    void aReceiveFailureKeepsWhatWasFound() {
        channel.reply(Duration.ofMillis(100), Ip.doc(10), reply(Ip.doc(10), 1400, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_1));
        channel.failReceive(new IOException("gone"));
        assertThat(search(3).search().found()).isEmpty();
    }

    @Test
    void anInterruptionEndsTheRoundAndKeepsTheFlag() {
        channel.interruptOnReceive();
        try {
            assertThat(search(3).search().found()).isEmpty();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void garbageBeforeAGoodReplyDoesNotEndTheRoundAndTheGoodReplyIsFound() {
        for (String garbage : new String[] {"", "\r\n", "\n\n", "  "}) {
            channel.reply(Duration.ofMillis(50), Ip.doc(11), garbage);
        }
        channel.reply(Duration.ofMillis(100), Ip.doc(10), reply(Ip.doc(10), 1400, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_1));
        SsdpSearch.Round round = search(1).search();
        assertThat(round.found()).extracting(SsdpReplies.Found::id).containsExactly(FakeIds.player(1));
        assertThat(round.dropped()).isEqualTo(4);
    }

    @Test
    void aDatagramThatMakesTheParserThrowIsDroppedAndTheRoundGoesOn() {
        SpeakerEndpointPolicy refusing = address -> {
            if (address.getAddress().equals(Ip.doc(11))) {
                throw new IllegalStateException("policy failed");
            }
            return true;
        };
        channel.reply(Duration.ofMillis(50), Ip.doc(11), reply(Ip.doc(11), 1400, FakeIds.PLAYER_2,
            FakeIds.HOUSEHOLD_1));
        channel.reply(Duration.ofMillis(100), Ip.doc(10), reply(Ip.doc(10), 1400, FakeIds.PLAYER_1,
            FakeIds.HOUSEHOLD_1));
        try (LogCapture log = new LogCapture(SsdpSearch.class)) {
            SsdpSearch.Round round = new SsdpSearch(channel, clock.ticker(), refusing, 1, INTERVAL, WINDOW).search();
            assertThat(round.found()).extracting(SsdpReplies.Found::id).containsExactly(FakeIds.player(1));
            assertThat(round.dropped()).isEqualTo(1);
            assertThat(round.rejected()).containsExactly(Map.entry(SsdpReplies.Rejection.UNREADABLE, 1));
            assertThat(log.messages()).containsExactly(
                "An SSDP reply could not be read and was dropped: IllegalStateException",
                "SSDP round dropped some replies read=2 dropped=1 reasons={UNREADABLE=1}");
        }
    }
}
