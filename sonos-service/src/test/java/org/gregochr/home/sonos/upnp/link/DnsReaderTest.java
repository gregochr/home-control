package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The bounds of every read: a position or a range outside the packet ends it as malformed, on either side. */
class DnsReaderTest {

    private final DnsReader reader = new DnsReader(new byte[] {1, 2, 3, 4, 5});

    private static void assertMalformed(Runnable read) {
        assertThatThrownBy(read::run).isInstanceOf(PacketException.class)
            .extracting(failure -> ((PacketException) failure).reason()).isEqualTo(MdnsRejection.MALFORMED);
    }

    @Test
    void readsNumbersAtTheEdgesOfThePacket() {
        assertThat(reader.length()).isEqualTo(5);
        assertThat(reader.u8(0)).isEqualTo(1);
        assertThat(reader.u8(4)).isEqualTo(5);
        assertThat(reader.u16(3)).isEqualTo(0x0405);
        assertThat(reader.u32(1)).isEqualTo(0x02030405L);
    }

    @Test
    void aBytePastEitherEndIsMalformed() {
        assertMalformed(() -> reader.u8(-1));
        assertMalformed(() -> reader.u8(5));
        assertMalformed(() -> reader.u16(4));
        assertMalformed(() -> reader.u32(2));
    }

    @Test
    void aHighByteIsReadUnsigned() {
        assertThat(new DnsReader(new byte[] {(byte) 0xFF, (byte) 0xFE}).u16(0)).isEqualTo(0xFFFE);
        assertThat(new DnsReader(new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF}).u32(0))
            .isEqualTo(0xFFFFFFFFL);
    }

    @Test
    void textIsTakenByteForByteAndMayBeEmptyAtTheEnd() {
        assertThat(reader.text(0, 5)).isEqualTo("\u0001\u0002\u0003\u0004\u0005");
        assertThat(reader.text(5, 0)).isEmpty();
        assertThat(new DnsReader(new byte[] {(byte) 0xE9}).text(0, 1)).isEqualTo("é");
    }

    @Test
    void textOutsideThePacketIsMalformed() {
        assertMalformed(() -> reader.text(-1, 1));
        assertMalformed(() -> reader.text(0, -1));
        assertMalformed(() -> reader.text(0, 6));
        assertMalformed(() -> reader.text(5, 1));
    }

    @Test
    void aNameStartingOutsideItsBoundIsMalformed() {
        assertMalformed(() -> reader.name(-1, 5));
        assertMalformed(() -> reader.name(5, 5));
        assertMalformed(() -> reader.name(0, 0));
    }

    @Test
    void aPointerWhoseTwoBytesDoNotFitInTheBoundIsMalformed() {
        byte[] data = new byte[20];
        data[14] = (byte) 0xC0;
        data[15] = 12;

        assertMalformed(() -> new DnsReader(data).name(14, 15));
    }

    @Test
    void aNameWhoseTerminatorIsTheFirstByteOutsideItsBoundIsMalformed() {
        DnsReader inner = new DnsReader(new byte[] {3, 'a', 'b', 'c', 0});

        assertMalformed(() -> inner.name(0, 4));
        assertThat(inner.name(0, 5).labels()).containsExactly("abc");
    }

    @Test
    void aPointerThatEndsExactlyAtTheBoundIsFollowedToTheFirstByteAfterTheHeader() {
        byte[] data = new byte[16];
        data[14] = (byte) 0xC0;
        data[15] = 12;

        DnsName name = new DnsReader(data).name(14, 16);

        assertThat(name.labels()).isEmpty();
        assertThat(name.end()).isEqualTo(16);
    }

    @Test
    void aPointerIntoTheHeaderToItselfOrForwardIsMalformed() {
        byte[] data = new byte[20];
        data[14] = (byte) 0xC0;
        data[15] = 11;
        assertMalformed(() -> new DnsReader(data).name(14, 20));
        data[15] = 14;
        assertMalformed(() -> new DnsReader(data).name(14, 20));
        data[15] = 17;
        assertMalformed(() -> new DnsReader(data).name(14, 20));
        data[15] = 13;
        assertThat(new DnsReader(data).name(14, 20).labels()).isEmpty();
    }

    @Test
    void aNameMayFollowSixteenPointersButNotSeventeen() {
        byte[] data = new byte[12 + 1 + 17 * 2];
        data[12] = 0;
        for (int i = 0; i < 17; i++) {
            int at = 13 + i * 2;
            data[at] = (byte) 0xC0;
            data[at + 1] = (byte) (i == 0 ? 12 : at - 2);
        }
        int sixteenth = 13 + 15 * 2;
        int seventeenth = 13 + 16 * 2;

        assertThat(new DnsReader(data).name(sixteenth, data.length).labels()).isEmpty();
        assertMalformed(() -> new DnsReader(data).name(seventeenth, data.length));
    }

    @Test
    void aPointerBackToTheStartOfTheNameItIsInIsALoopAndMalformed() {
        byte[] data = new byte[16];
        data[12] = 1;
        data[13] = 'a';
        data[14] = (byte) 0xC0;
        data[15] = 12;

        assertMalformed(() -> new DnsReader(data).name(12, 16));
        assertMalformed(() -> new DnsReader(data).skipName(12, 16));
    }

    @Test
    void twoNamesThatPointAtEachOtherAreMalformedWhicheverIsReadFirst() {
        byte[] data = new byte[18];
        data[12] = 1;
        data[13] = 'a';
        data[14] = (byte) 0xC0;
        data[15] = 16;
        data[16] = 1;
        data[17] = 'b';
        assertMalformed(() -> new DnsReader(data).name(12, 16));
    }

    @Test
    void skippingANameEndsWhereReadingItDoesAndAppliesTheSameRules() {
        byte[] data = new byte[20];
        data[12] = 2;
        data[13] = 'a';
        data[14] = 'b';
        data[15] = 0;
        data[16] = (byte) 0xC0;
        data[17] = 12;
        DnsReader reader = new DnsReader(data);

        assertThat(reader.skipName(12, 20)).isEqualTo(reader.name(12, 20).end()).isEqualTo(16);
        assertThat(reader.skipName(16, 20)).isEqualTo(reader.name(16, 20).end()).isEqualTo(18);
        assertMalformed(() -> reader.skipName(-1, 20));
        assertMalformed(() -> reader.skipName(19, 19));
    }
}
