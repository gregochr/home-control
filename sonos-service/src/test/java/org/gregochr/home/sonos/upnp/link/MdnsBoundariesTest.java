package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.CLASS_IN;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.ROOM;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TTL;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TYPE_PTR;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TYPE_TXT;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.instance;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.name;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.service;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.txt;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Arrays;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.MdnsPacketBuilder;
import org.junit.jupiter.api.Test;

/** The exact edges of the parser's and the round's rules: one step inside is accepted, one step outside is not. */
class MdnsBoundariesTest {

    private static final String PLAYER = MdnsRig.player(10);
    private static final String LOCATION = MdnsRig.location(MdnsRig.host(10), 1400);

    private final MdnsRig rig = new MdnsRig();

    private static MdnsRejection rejectionOf(byte[] packet) {
        return ((MdnsMessages.Outcome.Rejected) MdnsMessages.parse(packet)).reason();
    }

    private static byte[] txtOnly(byte[] txtData) {
        return MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, instance(PLAYER, ROOM))
            .additional(instance(PLAYER, ROOM), TYPE_TXT, CLASS_IN, TTL, txtData).build();
    }

    @Test
    void aPtrWhoseOwnerIsNotTheServiceAddsNoInstance() {
        byte[] packet = MdnsPacketBuilder.response()
            .answer(name("_other", "_tcp", "local"), TYPE_PTR, CLASS_IN, TTL, instance(PLAYER, ROOM))
            .additional(instance(PLAYER, ROOM), TYPE_TXT, CLASS_IN, TTL,
                txt(MdnsPacketBuilder.speakerTxt(PLAYER, FakeIds.HOUSEHOLD_1, LOCATION))).build();

        assertThat(MdnsMessages.parse(packet)).isInstanceOf(MdnsMessages.Outcome.Rejected.class);
    }

    @Test
    void aPtrWhoseTargetIsAnInstanceOfAnotherServiceAddsNoInstance() {
        byte[] packet = MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, name(PLAYER + "@" + "Room", "_airplay", "_tcp", "local"))
            .additional(name(PLAYER + "@" + "Room", "_airplay", "_tcp", "local"), TYPE_TXT, CLASS_IN, TTL,
                txt(MdnsPacketBuilder.speakerTxt(PLAYER, FakeIds.HOUSEHOLD_1, LOCATION))).build();

        assertThat(MdnsMessages.parse(packet)).isInstanceOf(MdnsMessages.Outcome.Rejected.class);
    }

    @Test
    void aTxtOfAnOwnerThatIsNotTheInstanceAddsNothing() {
        byte[] packet = MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, instance(PLAYER, ROOM))
            .additional(name("elsewhere", "_sonos", "_tcp", "local"), TYPE_TXT, CLASS_IN, TTL,
                txt(MdnsPacketBuilder.speakerTxt(PLAYER, FakeIds.HOUSEHOLD_1, LOCATION))).build();

        assertThat(rejectionOf(packet)).isEqualTo(MdnsRejection.INCOMPLETE);
    }

    @Test
    void aQuestionThatEndsExactlyAtTheEndOfThePacketIsReadAndThePacketHasNoInstance() {
        byte[] packet = MdnsPacketBuilder.response().question(service(), TYPE_PTR, CLASS_IN).build();

        assertThat(rejectionOf(packet)).isNotEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aQuestionThatRunsOnePastTheEndOfThePacketIsMalformed() {
        byte[] whole = MdnsPacketBuilder.response().question(service(), TYPE_PTR, CLASS_IN).build();
        byte[] cut = Arrays.copyOf(whole, whole.length - 1);

        assertThat(rejectionOf(cut)).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aTxtStringThatRunsPastItsRecordIntoTheNextOneIsMalformed() {
        byte[] packet = MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, instance(PLAYER, ROOM))
            .additional(instance(PLAYER, ROOM), TYPE_TXT, CLASS_IN, TTL, new byte[] {6, 'a', 'b'})
            .additional(name("pad", "local"), TYPE_TXT, CLASS_IN, TTL, new byte[] {1, 'x', 1, 'y', 1, 'z', 1, 'w'})
            .build();

        assertThat(rejectionOf(packet)).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aTxtStringThatFillsItsRecordExactlyIsRead() {
        byte[] packet = txtOnly(txt(MdnsPacketBuilder.speakerTxt(PLAYER, FakeIds.HOUSEHOLD_1, LOCATION)));

        assertThat(MdnsMessages.parse(packet)).isInstanceOf(MdnsMessages.Outcome.Parsed.class);
    }

    @Test
    void aValuelessKeyOfInterestIsKeptAsEmptyAndAnUnlistedKeyMayRepeat() {
        byte[] packet = txtOnly(txt("location", "hhid=" + FakeIds.HOUSEHOLD_1, "uuid=" + PLAYER, "other=1", "other=2"));

        MdnsMessages.Outcome outcome = MdnsMessages.parse(packet);

        assertThat(outcome).isInstanceOf(MdnsMessages.Outcome.Parsed.class);
        assertThat(((MdnsMessages.Outcome.Parsed) outcome).service().location()).isEmpty();
    }

    @Test
    void anInstanceWhoseUuidIsInvalidButWhoseNameStartsWithItIsStillRefused() {
        byte[] packet = MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, instance("NOT_A_PLAYER", ROOM))
            .additional(instance("NOT_A_PLAYER", ROOM), TYPE_TXT, CLASS_IN, TTL,
                txt(MdnsPacketBuilder.speakerTxt("NOT_A_PLAYER", FakeIds.HOUSEHOLD_1, LOCATION))).build();
        rig.channel.packet(Duration.ofMillis(100), MdnsRig.source(10), packet);

        MdnsSearch.Round round = rig.search(3).search();

        assertThat(round.found()).isEmpty();
        assertThat(round.rejected()).containsEntry(MdnsRejection.ID, 1);
    }

    @Test
    void aQueryIsNotSentBeforeItsTimeJustBecauseAPacketCameEarly() {
        rig.speaks(10, 500);

        rig.search(3).search();

        assertThat(rig.channel.sendOffsets()).containsExactly(Duration.ZERO, Duration.ofSeconds(1),
            Duration.ofSeconds(2));
    }

    @Test
    void noMoreQueriesAreSentOnceTheSendsAreUsedEvenWhenAPacketComesLater() {
        rig.speaks(10, 3200);

        rig.search(3).search();

        assertThat(rig.channel.sendOffsets()).containsExactly(Duration.ZERO, Duration.ofSeconds(1),
            Duration.ofSeconds(2));
    }

    @Test
    void aSendWhoseTimeIsExactlyTheEndOfTheWindowIsNotSent() {
        MdnsSearch search = new MdnsSearch(() -> rig.channel, rig.clock.ticker(), MdnsRig.ANY_1400, 10,
            Duration.ofSeconds(1), Duration.ofSeconds(3));

        search.search();

        assertThat(rig.channel.sendOffsets()).containsExactly(Duration.ZERO, Duration.ofSeconds(1),
            Duration.ofSeconds(2));
    }

    @Test
    void theInstanceNameMustStartWithTheUuidAndAnAtSign() {
        byte[] packet = MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, name(PLAYER, "_sonos", "_tcp", "local"))
            .additional(name(PLAYER, "_sonos", "_tcp", "local"), TYPE_TXT, CLASS_IN, TTL,
                txt(MdnsPacketBuilder.speakerTxt(PLAYER, FakeIds.HOUSEHOLD_1, LOCATION))).build();
        rig.channel.packet(Duration.ofMillis(100), new InetSocketAddress(MdnsRig.host(10), 5353), packet);

        assertThat(rig.search(3).search().rejected()).containsEntry(MdnsRejection.ID, 1);
    }

    @Test
    void sixtyFourQuestionsAreReadAndSixtyFiveEntriesInAllAreRefusedBeforeAnyIsRead() {
        MdnsPacketBuilder atLimit = MdnsPacketBuilder.response();
        for (int i = 0; i < 64; i++) {
            atLimit.question(service(), TYPE_PTR, CLASS_IN);
        }

        assertThat(rejectionOf(atLimit.build())).isNotEqualTo(MdnsRejection.MALFORMED);
        assertThat(rejectionOf(MdnsPacketBuilder.response().buildWithCounts(65, 0, 0, 0)))
            .isEqualTo(MdnsRejection.MALFORMED);
        assertThat(rejectionOf(MdnsPacketBuilder.response().buildWithCounts(1, 64, 0, 0)))
            .isEqualTo(MdnsRejection.MALFORMED);
    }
}
