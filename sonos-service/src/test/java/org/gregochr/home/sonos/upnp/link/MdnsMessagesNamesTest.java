package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.CLASS_IN;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.HEADER;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TTL;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TYPE_A;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.TYPE_PTR;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.address;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.cat;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.instance;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.label;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.name;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.pointer;
import static org.gregochr.home.sonos.testing.MdnsPacketBuilder.service;

import java.util.Arrays;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.MdnsPacketBuilder;
import org.junit.jupiter.api.Test;

/** The header and name rules of an mDNS packet: each bound, at its limit and one past it. */
class MdnsMessagesNamesTest {

    private static final byte[] A_DATA = address(192, 0, 2, 10);

    private static MdnsMessages.Outcome outcome(byte[] packet) {
        return MdnsMessages.parse(packet);
    }

    private static MdnsRejection rejection(byte[] packet) {
        MdnsMessages.Outcome outcome = outcome(packet);
        assertThat(outcome).isInstanceOf(MdnsMessages.Outcome.Rejected.class);
        return ((MdnsMessages.Outcome.Rejected) outcome).reason();
    }

    private static boolean parsed(byte[] packet) {
        return outcome(packet) instanceof MdnsMessages.Outcome.Parsed;
    }

    /** A valid announcement with one more A record whose owner is the name under test. */
    private static byte[] withOwner(byte[] owner) {
        return announcement().additional(owner, TYPE_A, CLASS_IN, TTL, A_DATA).build();
    }

    private static MdnsPacketBuilder announcement() {
        return MdnsPacketBuilder.response()
            .answer(service(), TYPE_PTR, CLASS_IN, TTL, instance(FakeIds.PLAYER_1, MdnsPacketBuilder.ROOM))
            .additional(instance(FakeIds.PLAYER_1, MdnsPacketBuilder.ROOM), MdnsPacketBuilder.TYPE_TXT, CLASS_IN,
                TTL, MdnsPacketBuilder.txt(MdnsPacketBuilder.speakerTxt(FakeIds.PLAYER_1, FakeIds.HOUSEHOLD_1,
                    MdnsPacketBuilder.LOCATION)));
    }

    private static byte[] labelOf(int length) {
        byte[] text = new byte[length];
        Arrays.fill(text, (byte) 'a');
        return cat(new byte[] {(byte) length}, text);
    }

    private static byte[] flags(byte[] packet, int flags) {
        return MdnsPacketBuilder.with(MdnsPacketBuilder.with(packet, 2, flags >> 8), 3, flags & 0xFF);
    }

    @Test
    void aWholeSpeakerPacketIsParsed() {
        assertThat(parsed(MdnsPacketBuilder.speaker())).isTrue();
    }

    @Test
    void aPacketOfJustTheTwelveByteHeaderIsReadAndFoundIncomplete() {
        byte[] header = MdnsPacketBuilder.response().build();

        assertThat(header).hasSize(HEADER);
        assertThat(rejection(header)).isEqualTo(MdnsRejection.INCOMPLETE);
    }

    @Test
    void aPacketUnderTwelveBytesIsMalformed() {
        assertThat(rejection(new byte[0])).isEqualTo(MdnsRejection.MALFORMED);
        assertThat(rejection(Arrays.copyOf(MdnsPacketBuilder.speaker(), HEADER - 1))).isEqualTo(
            MdnsRejection.MALFORMED);
    }

    @Test
    void aPacketOfExactlyNineThousandBytesIsReadAndOneByteMoreIsMalformed() {
        byte[] base = MdnsPacketBuilder.speaker();
        byte[] owner = name("pad");
        int padding = MdnsMessages.MAX_PACKET - base.length - owner.length - 10;
        byte[] atLimit = cat(base, owner, new byte[] {0, 99, 0, 1, 0, 0, 0, 120, (byte) (padding >> 8),
            (byte) padding}, new byte[padding]);
        atLimit[11] = (byte) (atLimit[11] + 1);

        assertThat(atLimit).hasSize(MdnsMessages.MAX_PACKET);
        assertThat(parsed(atLimit)).isTrue();
        assertThat(rejection(cat(atLimit, new byte[1]))).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aPacketThatIsNotAResponseIsMalformed() {
        assertThat(rejection(flags(MdnsPacketBuilder.speaker(), 0x0400))).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aNonzeroOpcodeIsMalformedInEachOfItsFourBits() {
        for (int bit : new int[] {0x0800, 0x1000, 0x2000, 0x4000}) {
            assertThat(rejection(flags(MdnsPacketBuilder.speaker(), 0x8400 | bit))).as("bit " + bit)
                .isEqualTo(MdnsRejection.MALFORMED);
        }
    }

    @Test
    void aNonzeroResponseCodeIsMalformedInEachOfItsFourBits() {
        for (int bit : new int[] {1, 2, 4, 8}) {
            assertThat(rejection(flags(MdnsPacketBuilder.speaker(), 0x8400 | bit))).as("bit " + bit)
                .isEqualTo(MdnsRejection.MALFORMED);
        }
    }

    @Test
    void theOtherFlagBitsAreNotLookedAt() {
        assertThat(parsed(flags(MdnsPacketBuilder.speaker(), 0x8000 | 0x0400 | 0x0100 | 0x0080 | 0x0040 | 0x0020
            | 0x0010))).isTrue();
    }

    @Test
    void aTruncatedResponseIsNamedTruncatedNotReassembled() {
        assertThat(rejection(flags(MdnsPacketBuilder.speaker(), 0x8600))).isEqualTo(MdnsRejection.TRUNCATED);
    }

    @Test
    void aLabelOfExactlySixtyThreeBytesIsReadAndTheEncodingHasNoRoomForSixtyFour() {
        assertThat(parsed(withOwner(cat(labelOf(63), new byte[] {0})))).isTrue();
        assertThat(rejection(withOwner(cat(labelOf(64), new byte[] {0})))).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aNameOfExactlyTwoHundredAndFiftyFiveBytesIsReadAndOneMoreIsMalformed() {
        byte[] atLimit = cat(labelOf(63), labelOf(63), labelOf(63), labelOf(61), new byte[] {0});
        byte[] over = cat(labelOf(63), labelOf(63), labelOf(63), labelOf(62), new byte[] {0});

        assertThat(atLimit).hasSize(255);
        assertThat(parsed(withOwner(atLimit))).isTrue();
        assertThat(rejection(withOwner(over))).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aLabelWhoseTopBitsAreZeroOneOrOneZeroIsMalformed() {
        assertThat(rejection(withOwner(cat(new byte[] {0x40, 'a'}, new byte[] {0})))).isEqualTo(
            MdnsRejection.MALFORMED);
        assertThat(rejection(withOwner(cat(new byte[] {(byte) 0x80, 'a'}, new byte[] {0})))).isEqualTo(
            MdnsRejection.MALFORMED);
    }

    @Test
    void aPointerBackToAnEarlierNameIsFollowed() {
        MdnsPacketBuilder builder = announcement();
        int earlier = builder.position();
        byte[] packet = builder.additional(name("host", "local"), TYPE_A, CLASS_IN, TTL, A_DATA)
            .additional(cat(label("other"), pointer(earlier + 5)), TYPE_A, CLASS_IN, TTL, A_DATA).build();

        assertThat(parsed(packet)).isTrue();
    }

    @Test
    void aPointerAtOrAfterItsOwnOffsetIsMalformed() {
        MdnsPacketBuilder forward = announcement();
        int here = forward.position();
        MdnsPacketBuilder self = announcement();

        assertThat(rejection(forward.additional(pointer(here + 16), TYPE_A, CLASS_IN, TTL, A_DATA).build()))
            .isEqualTo(MdnsRejection.MALFORMED);
        assertThat(rejection(self.additional(pointer(here), TYPE_A, CLASS_IN, TTL, A_DATA).build()))
            .isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aPointerToTheByteJustBeforeItIsFollowed() {
        MdnsPacketBuilder builder = announcement().additional(service(), TYPE_PTR, CLASS_IN, TTL, name("x"));
        int before = builder.position() - 1;

        assertThat(parsed(builder.additional(pointer(before), TYPE_A, CLASS_IN, TTL, A_DATA).build())).isTrue();
    }

    @Test
    void twoPointersThatPointAtEachOtherAreMalformed() {
        MdnsPacketBuilder builder = announcement();
        int first = builder.position();
        builder.additional(pointer(first + 16), TYPE_A, CLASS_IN, TTL, A_DATA);

        assertThat(rejection(builder.additional(pointer(first), TYPE_A, CLASS_IN, TTL, A_DATA).build()))
            .isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aPointerIntoTheHeaderIsMalformedAndOneToTheFirstByteAfterItIsNot() {
        assertThat(rejection(withOwner(pointer(HEADER - 1)))).isEqualTo(MdnsRejection.MALFORMED);
        assertThat(rejection(withOwner(pointer(0)))).isEqualTo(MdnsRejection.MALFORMED);
        assertThat(parsed(withOwner(pointer(HEADER)))).isTrue();
    }

    @Test
    void aNameThatFollowsSixteenPointersIsReadAndSeventeenAreMalformed() {
        assertThat(parsed(chainOf(16))).isTrue();
        assertThat(rejection(chainOf(17))).isEqualTo(MdnsRejection.MALFORMED);
    }

    /** The last record's owner is a chain of the given number of pointers that ends at the service name. */
    private static byte[] chainOf(int pointers) {
        MdnsPacketBuilder builder = announcement();
        int link = HEADER;
        for (int i = 0; i < pointers; i++) {
            int at = builder.position();
            builder.additional(pointer(link), TYPE_A, CLASS_IN, TTL, A_DATA);
            link = at;
        }
        return builder.build();
    }

    @Test
    void aNameThatRunsPastTheEndOfThePacketIsMalformed() {
        byte[] packet = announcement().raw(new byte[] {5, 'a', 'b'}).buildWithCounts(0, 1, 0, 2);

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aNameWithNoRootBeforeTheEndOfThePacketIsMalformed() {
        byte[] packet = announcement().raw(new byte[] {1, 'a'}).buildWithCounts(0, 1, 0, 2);

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aPointerWithOnlyItsFirstByteLeftIsMalformed() {
        byte[] packet = announcement().raw(new byte[] {(byte) 0xC0}).buildWithCounts(0, 1, 0, 2);

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aNameInRecordDataThatRunsPastTheDataIsMalformedEvenWhenThePacketHasMoreBytes() {
        byte[] packet = announcement().additional(service(), TYPE_PTR, CLASS_IN, TTL, new byte[] {3, 'a', 'b'})
            .additional(name("x"), TYPE_A, CLASS_IN, TTL, A_DATA).build();

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aNameInRecordDataWithNoRootInsideTheDataIsMalformed() {
        byte[] packet = announcement().additional(service(), TYPE_PTR, CLASS_IN, TTL, new byte[] {1, 'a'})
            .additional(name("x"), TYPE_A, CLASS_IN, TTL, A_DATA).build();

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aPointerInRecordDataIsFollowedOutsideTheData() {
        byte[] packet = announcement().additional(service(), TYPE_PTR, CLASS_IN, TTL, pointer(HEADER)).build();

        assertThat(parsed(packet)).isTrue();
    }

    @Test
    void aPointerInRecordDataThatIsCutByTheEndOfTheDataIsMalformed() {
        byte[] packet = announcement().additional(service(), TYPE_PTR, CLASS_IN, TTL, new byte[] {(byte) 0xC0})
            .additional(name("x"), TYPE_A, CLASS_IN, TTL, A_DATA).build();

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void sixtyFourRecordsAreReadAndSixtyFiveAreMalformed() {
        MdnsPacketBuilder atLimit = announcement();
        for (int i = 0; i < 62; i++) {
            atLimit.additional(name("h"), TYPE_A, CLASS_IN, TTL, A_DATA);
        }
        MdnsPacketBuilder over = announcement();
        for (int i = 0; i < 63; i++) {
            over.additional(name("h"), TYPE_A, CLASS_IN, TTL, A_DATA);
        }

        assertThat(parsed(atLimit.build())).isTrue();
        assertThat(rejection(over.build())).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void theThreeRecordCountsAreAddedAsUnsignedNumbers() {
        byte[] packet = announcement().buildWithCounts(0, 0xFFFF, 0xFFFF, 2);

        assertThat(rejection(packet)).isEqualTo(MdnsRejection.MALFORMED);
        assertThat(rejection(announcement().buildWithCounts(0, 0, 0, 0xFFFF))).isEqualTo(MdnsRejection.MALFORMED);
        assertThat(rejection(announcement().buildWithCounts(0, 0, 0xFFFF, 0))).isEqualTo(MdnsRejection.MALFORMED);
        assertThat(rejection(announcement().buildWithCounts(0, 0xFFFF, 0, 0))).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void aCountOfRecordsPastTheEndOfThePacketIsMalformed() {
        assertThat(rejection(announcement().buildWithCounts(0, 1, 0, 3))).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void theSectionACountsRecordInDoesNotMatterToWhatIsRead() {
        assertThat(parsed(announcement().buildWithCounts(0, 0, 0, 2))).isTrue();
        assertThat(parsed(announcement().buildWithCounts(0, 0, 2, 0))).isTrue();
    }

    @Test
    void aPacketThatRefusesIsRefusedWithoutAnyOfItsBytesInTheException() {
        PacketException refusal = new PacketException(MdnsRejection.MALFORMED);

        assertThat(refusal.reason()).isEqualTo(MdnsRejection.MALFORMED);
        assertThat(refusal.getMessage()).isNull();
        assertThat(refusal.getCause()).isNull();
        assertThat(refusal.getStackTrace()).isEmpty();
    }
}
