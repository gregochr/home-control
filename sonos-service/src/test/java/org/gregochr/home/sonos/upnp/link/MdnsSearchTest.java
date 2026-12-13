package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.CLASS_IN;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TTL;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TYPE_PTR;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TYPE_TXT;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.instance;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.service;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.txt;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.MdnsPacketBuilder;
import org.junit.jupiter.api.Test;

/** One mDNS round: when it sends, how long it listens, what it sorts out unread, and how much it will read. */
class MdnsSearchTest {

    private final MdnsRig rig = new MdnsRig();

    @Test
    void sendsThreeTimesOneSecondApartAndCollectsForThreeAndAHalfSeconds() {
        MdnsSearch.Round round = rig.search(3).search();

        assertThat(rig.channel.sendOffsets()).containsExactly(Duration.ZERO, Duration.ofSeconds(1),
            Duration.ofSeconds(2));
        assertThat(round.found()).isEmpty();
        assertThat(round.read()).isZero();
        assertThat(rig.clock.instant()).isEqualTo(ManualClock.DEFAULT_START.plus(MdnsRig.WINDOW));
        assertThat(rig.channel.closed()).isTrue();
    }

    @Test
    void neverSendsAtOrAfterTheEndOfTheWindow() {
        rig.search(20).search();

        assertThat(rig.channel.sendOffsets()).hasSize(4).last().isEqualTo(Duration.ofSeconds(3));
    }

    @Test
    void aSingleSendIsSentOnce() {
        rig.search(1).search();

        assertThat(rig.channel.sendOffsets()).containsExactly(Duration.ZERO);
    }

    @Test
    void collectsResponsesInsideTheWindowAndIgnoresThoseAfterIt() {
        rig.speaks(10, 100).speaks(11, 3400).speaks(12, 3600);

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.found()).containsExactly(MdnsRig.claim(10), MdnsRig.claim(11));
        assertThat(round.read()).isEqualTo(2);
        assertThat(round.parsed()).isEqualTo(2);
        assertThat(round.ignored()).isZero();
        assertThat(round.dropped()).isZero();
    }

    @Test
    void aResponseArrivingExactlyAtTheEndOfTheWindowIsStillCollected() {
        rig.speaks(10, 3500);

        assertThat(rig.search(3).search().found()).containsExactly(MdnsRig.claim(10));
    }

    @Test
    void aSpeakerHeardTwiceIsOneClaim() {
        rig.speaks(10, 100).speaks(10, 1100).speaks(10, 2100);

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.found()).containsExactly(MdnsRig.claim(10));
        assertThat(round.parsed()).isEqualTo(3);
    }

    @Test
    void aPacketFromAnotherSourcePortIsIgnoredNotParsed() {
        rig.channel.packet(Duration.ofMillis(100), new InetSocketAddress(MdnsRig.host(10), 5354), MdnsRig.speaker(10));

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.found()).isEmpty();
        assertThat(round.read()).isEqualTo(1);
        assertThat(round.ignored()).isEqualTo(1);
        assertThat(round.parsed()).isZero();
        assertThat(round.rejected()).isEmpty();
    }

    @Test
    void aQueryIsIgnoredNotParsed() {
        byte[] query = MdnsPacketBuilder.with(MdnsRig.speaker(10), 2, 0);
        rig.channel.packet(Duration.ofMillis(100), MdnsRig.source(10), query);

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.ignored()).isEqualTo(1);
        assertThat(round.parsed()).isZero();
    }

    @Test
    void aResponseAboutAnotherServiceIsIgnoredNotParsed() {
        byte[] other = MdnsPacketBuilder.response().answer(MdnsPacketBuilder.name("_airplay", "_tcp", "local"),
            TYPE_PTR, CLASS_IN, TTL, MdnsPacketBuilder.name("a", "_airplay", "_tcp", "local")).build();
        rig.channel.packet(Duration.ofMillis(100), MdnsRig.source(10), other);

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.ignored()).isEqualTo(1);
        assertThat(round.parsed()).isZero();
        assertThat(round.rejected()).isEmpty();
    }

    @Test
    void theDottedServiceTextAloneDoesNotMakeAPacketACandidate() {
        byte[] dotted = MdnsPacketBuilder.response().raw("_sonos._tcp.local".getBytes(
            StandardCharsets.US_ASCII)).build();
        rig.channel.packet(Duration.ofMillis(100), MdnsRig.source(10), dotted);

        assertThat(rig.search(3).search().parsed()).isZero();
    }

    @Test
    void aCandidateIsRecognisedWithTheServiceNameCompressedAfterItsFirstMentionAndInMixedCase() {
        rig.channel.packet(Duration.ofMillis(100), MdnsRig.source(10), MdnsPacketBuilder.compressedSpeaker(
            MdnsRig.player(10), FakeIds.HOUSEHOLD_1, MdnsRig.location(MdnsRig.host(10), 1400)));
        byte[] mixed = MdnsPacketBuilder.response()
            .answer(MdnsPacketBuilder.name("_SONOS", "_TCP", "LOCAL"), TYPE_PTR, CLASS_IN, TTL,
                instance(MdnsRig.player(11), MdnsPacketBuilder.ROOM))
            .additional(instance(MdnsRig.player(11), MdnsPacketBuilder.ROOM), TYPE_TXT, CLASS_IN, TTL,
                txt(MdnsPacketBuilder.speakerTxt(MdnsRig.player(11), FakeIds.HOUSEHOLD_1,
                    MdnsRig.location(MdnsRig.host(11), 1400)))).build();
        rig.channel.packet(Duration.ofMillis(200), MdnsRig.source(11), mixed);

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.found()).containsExactly(MdnsRig.claim(10), MdnsRig.claim(11));
    }

    @Test
    void aRoundReadsAtMostOneThousandAndTwentyFourPackets() {
        for (int i = 0; i < 1025; i++) {
            rig.channel.packet(Duration.ofMillis(10 + i), MdnsRig.source(10), new byte[3]);
        }

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.read()).isEqualTo(1024);
        assertThat(round.ignored()).isEqualTo(1024);
        assertThat(rig.clock.instant()).isBefore(ManualClock.DEFAULT_START.plus(MdnsRig.WINDOW));
    }

    @Test
    void aRoundThatGetsExactlyTheMostItReadsReadsThemAll() {
        for (int i = 0; i < 1024; i++) {
            rig.channel.packet(Duration.ofMillis(10 + i), MdnsRig.source(10), new byte[3]);
        }

        assertThat(rig.search(3).search().read()).isEqualTo(1024);
    }

    @Test
    void aRoundParsesAtMostSixtyFourCandidatesAndIgnoresTheRestUnread() {
        for (int i = 1; i <= 70; i++) {
            rig.speaks(i, 10 + i);
        }

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.parsed()).isEqualTo(64);
        assertThat(round.ignored()).isEqualTo(6);
        assertThat(round.found()).hasSize(64).first().isEqualTo(MdnsRig.claim(1));
        assertThat(round.found()).last().isEqualTo(MdnsRig.claim(64));
    }

    @Test
    void sixtyFourCandidatesAreAllParsedAndNoneIsIgnored() {
        for (int i = 1; i <= 64; i++) {
            rig.speaks(i, 10 + i);
        }

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.parsed()).isEqualTo(64);
        assertThat(round.ignored()).isZero();
        assertThat(round.found()).hasSize(64);
    }

    @Test
    void junkThatIsNotACandidateCannotUseUpTheParsingBudget() {
        for (int i = 0; i < 200; i++) {
            rig.channel.packet(Duration.ofMillis(10 + i), MdnsRig.source(90), new byte[20]);
        }
        rig.speaks(10, 400);

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.found()).containsExactly(MdnsRig.claim(10));
        assertThat(round.ignored()).isEqualTo(200);
    }

    @Test
    void aPacketWithMoreThanOneInstanceGivesNoClaimAtAll() {
        MdnsPacketBuilder forged = MdnsPacketBuilder.response();
        for (int i = 1; i <= 40; i++) {
            forged.answer(service(), TYPE_PTR, CLASS_IN, TTL, instance(MdnsRig.player(i), MdnsPacketBuilder.ROOM));
        }
        rig.channel.packet(Duration.ofMillis(100), MdnsRig.source(90), forged.build());
        rig.channel.packet(Duration.ofMillis(200), MdnsRig.source(91), forged.build());
        rig.speaks(10, 300);

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.found()).containsExactly(MdnsRig.claim(10));
        assertThat(round.rejected()).containsOnly(Map.entry(MdnsRejection.MULTIPLE, 2));
    }

    @Test
    void aPacketFromOutsideTheInterfacesNetworkIsDroppedAsOffLinkWithoutBeingParsed() {
        rig.channel.packet(Duration.ofMillis(100), new InetSocketAddress(Ip.v4(198, 51, 100, 7), 5353),
            MdnsRig.speaker(10));

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.found()).isEmpty();
        assertThat(round.rejected()).containsOnly(Map.entry(MdnsRejection.OFF_LINK, 1));
        assertThat(round.parsed()).isZero();
        assertThat(round.ignored()).isZero();
    }

    @Test
    void offLinkPacketsCannotUseUpTheParsingBudgetEither() {
        for (int i = 0; i < 100; i++) {
            rig.channel.packet(Duration.ofMillis(10 + i), new InetSocketAddress(Ip.v4(198, 51, 100, 7), 5353),
                MdnsRig.speaker(10));
        }
        rig.speaks(11, 500);

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.found()).containsExactly(MdnsRig.claim(11));
        assertThat(round.rejected()).containsOnly(Map.entry(MdnsRejection.OFF_LINK, 100));
    }

    @Test
    void theNetworkOfTheChannelDecidesWhatIsOnLink() {
        rig.channel.onNetwork(new AdvertisedSubnet.Prefix((Inet4Address) Ip.v4(198, 51, 100, 0), 24));
        rig.speaks(10, 100);

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.rejected()).containsOnly(Map.entry(MdnsRejection.OFF_LINK, 1));
    }

    @Test
    void aNewSpeakerIsFoundByAnotherRoundOfTheSameSearch() {
        MdnsSearch search = rig.search(3);
        rig.speaks(10, 100);

        assertThat(search.search().found()).containsExactly(MdnsRig.claim(10));
    }

    @Test
    void aVerdictPrintsWhetherItIsAClaimOrWhichCheckFailedAndNothingElse() {
        assertThat(MdnsSearch.Verdict.rejected(MdnsRejection.MALFORMED).toString()).isEqualTo("Verdict[MALFORMED]");
        assertThat(new MdnsSearch.Verdict(MdnsRig.claim(10), null).toString()).isEqualTo("Verdict[claim]");
    }

    @Test
    void theRoundPrintsOnlyItsCounts() {
        rig.speaks(10, 100);

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.toString()).isEqualTo("Round[found=1, read=1]");
    }

    @Test
    void aSocketThatFailsOnSendEndsTheRoundWithWhatItHasAndStillClosesTheChannel() {
        rig.channel.failSend(new IOException("boom"));

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.found()).isEmpty();
        assertThat(rig.channel.closed()).isTrue();
    }

    @Test
    void aSocketThatFailsOnReceiveEndsTheRoundAndStillClosesTheChannel() {
        rig.channel.failReceive(new IOException("boom"));

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.found()).isEmpty();
        assertThat(rig.channel.closed()).isTrue();
    }

    @Test
    void aPacketAfterTheWindowIsNeverReadEvenWhenAnotherSendWouldHaveBeenDueLater() {
        rig.speaks(10, 3700);

        MdnsSearch.Round round = rig.search(20).search();

        assertThat(round.read()).isZero();
        assertThat(round.found()).isEmpty();
    }

    @Test
    void aReceiveThatComesBackPastTheEndOfTheWindowEndsTheRoundWithNoFurtherQuery() {
        rig.channel.stallOnNextReceive(Duration.ofSeconds(5));

        rig.search(3).search();

        assertThat(rig.channel.sendOffsets()).containsExactly(Duration.ZERO);
    }

    @Test
    void aReceiveThatComesBackLateButInsideTheWindowLeavesTheRemainingQueriesToGoOutAtOnce() {
        rig.channel.stallOnNextReceive(Duration.ofMillis(1500));

        rig.search(3).search();

        assertThat(rig.channel.sendOffsets()).containsExactly(Duration.ZERO, Duration.ofMillis(2500),
            Duration.ofMillis(2500));
    }

    @Test
    void everyLocationCheckMapsToTheRejectionOfTheSameName() {
        for (LocationRules.Failure failure : LocationRules.Failure.values()) {
            assertThat(MdnsSearch.rejectionOf(failure).name()).isEqualTo(failure.name());
            assertThat(SsdpReplies.rejectionOf(failure).name()).isEqualTo(failure.name());
        }
    }

    @Test
    void aQueryDueExactlyWhenTheWindowEndsIsNotSent() {
        new MdnsSearch(() -> rig.channel, rig.clock.ticker(), MdnsRig.ANY_1400, 5, Duration.ofSeconds(1),
            Duration.ofSeconds(3)).search();

        assertThat(rig.channel.sendOffsets()).containsExactly(Duration.ZERO, Duration.ofSeconds(1),
            Duration.ofSeconds(2));
    }
}
