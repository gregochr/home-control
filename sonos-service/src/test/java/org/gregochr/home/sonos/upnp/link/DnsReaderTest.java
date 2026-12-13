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
}
