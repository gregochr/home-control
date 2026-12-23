package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.sonos.relay.Frames.Codec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FrameScannerTest {

    private static byte[] header(int second, int third) {
        return new byte[] {(byte) 0xFF, (byte) second, (byte) third, 0, 0, 0, 0};
    }

    @ParameterizedTest(name = "rate {0}, length {1}")
    @CsvSource({"0, 100, 10666666", "4, 7, 23219954", "8, 200, 64000000", "11, 8191, 128000000",
        "12, 300, 139319727"})
    void anAdtsHeaderGivesItsLengthAndTime(int rate, int length, long nanos) {
        assertThat(FrameScanner.header(Frames.adtsHeader(rate, length), 0))
            .isEqualTo(new FrameScanner.Frame(length, nanos));
    }

    @Test
    void anAdtsFrameOfFourBlocksPlaysFourTimesAsLong() {
        byte[] header = Frames.adtsHeader(8, 100);
        header[6] |= 3;
        assertThat(FrameScanner.header(header, 0).nanos()).isEqualTo(256_000_000L);
    }

    @ParameterizedTest(name = "second {0}, third {1}")
    // MPEG-1 128 kbit/s at 44.1 kHz, padded or not; MPEG-2 64 kbit/s at 16 kHz; MPEG-2.5 8 kbit/s at 8 kHz.
    @CsvSource({"251, 144, 417, 26122448", "251, 146, 418, 26122448", "243, 136, 288, 36000000",
        "227, 24, 72, 72000000"})
    void anMp3HeaderGivesItsLengthAndTime(int second, int third, int length, long nanos) {
        assertThat(FrameScanner.header(header(second, third), 0))
            .isEqualTo(new FrameScanner.Frame(length, nanos));
    }

    @ParameterizedTest(name = "second {0}, third {1}")
    // Not a sync; a reserved version; layer II; free and bad bit rates; a reserved sample rate.
    @CsvSource({"27, 144", "235, 144", "253, 144", "251, 0", "251, 240", "251, 156"})
    void whatIsNotAFrameHeaderIsRefused(int second, int third) {
        assertThat(FrameScanner.header(header(second, third), 0)).isNull();
    }

    @Test
    void anAdtsHeaderWithAReservedRateOrTooShortALengthIsRefused() {
        assertThat(FrameScanner.header(Frames.adtsHeader(13, 100), 0)).isNull();
        assertThat(FrameScanner.header(Frames.adtsHeader(8, 6), 0)).isNull();
        assertThat(FrameScanner.header(new byte[7], 0)).isNull();
    }

    @Test
    void theFirstFrameIsOneThatAnotherFollows() {
        byte[] lone = Frames.join(new byte[10], Frames.adtsHeader(8, 100), new byte[200]);
        byte[] frames = Frames.join(lone, Frames.audio(Codec.AAC, 1, 2));
        assertThat(FrameScanner.firstFrame(frames, 0, frames.length)).isEqualTo(lone.length);
        assertThat(FrameScanner.firstFrame(frames, 0, lone.length + Codec.AAC.length())).isEqualTo(-1);
    }
}
