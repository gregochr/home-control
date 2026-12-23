package org.gregochr.home.sonos.relay;

/**
 * Reads ADTS (AAC) and MPEG layer III (MP3) frame headers. Pure: it holds nothing. The two differ in the layer
 * bits, so one scanner serves both.
 */
final class FrameScanner {

    /** The bytes needed to judge a header. */
    static final int HEADER_BYTES = 7;

    /** A frame: its length in bytes and how long its audio plays. */
    record Frame(int length, long nanos) {
    }

    private static final long SECOND = 1_000_000_000L;
    private static final int SYNC = 0xFF;
    private static final int[] ADTS_RATES = {96_000, 88_200, 64_000, 48_000, 44_100, 32_000, 24_000, 22_050,
        16_000, 12_000, 11_025, 8_000, 7_350};
    private static final int ADTS_SAMPLES = 1_024;
    private static final int[] MPEG1_KBPS = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320};
    private static final int[] MPEG2_KBPS = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160};
    private static final int[] MPEG1_RATES = {44_100, 48_000, 32_000};
    private static final int MPEG1 = 3;
    private static final int MPEG2 = 2;
    private static final int RESERVED_VERSION = 1;
    private static final int LAYER_III = 1;

    private FrameScanner() {
    }

    /**
     * Judges the header at an offset.
     *
     * @return the frame, or null if the bytes there are no frame header; at least
     *     {@link #HEADER_BYTES} bytes must be there
     */
    static Frame header(byte[] data, int at) {
        if ((data[at] & SYNC) != SYNC) {
            return null;
        }
        return (data[at + 1] & 0xF6) == 0xF0 ? adts(data, at) : mpeg(data, at);
    }

    /**
     * Finds the first frame at or after an offset that is followed by another frame header.
     *
     * @return the offset, or -1 if there is none in {@code [from, end)}
     */
    static int firstFrame(byte[] data, int from, int end) {
        for (int at = from; at + HEADER_BYTES <= end; at++) {
            Frame frame = header(data, at);
            if (frame != null && at + frame.length() + HEADER_BYTES <= end
                    && header(data, at + frame.length()) != null) {
                return at;
            }
        }
        return -1;
    }

    private static Frame adts(byte[] data, int at) {
        int rateIndex = (data[at + 2] >> 2) & 0x0F;
        int length = (data[at + 3] & 0x03) << 11 | (data[at + 4] & SYNC) << 3 | (data[at + 5] & SYNC) >> 5;
        if (rateIndex >= ADTS_RATES.length || length < HEADER_BYTES) {
            return null;
        }
        int blocks = (data[at + 6] & 0x03) + 1;
        return new Frame(length, SECOND * ADTS_SAMPLES * blocks / ADTS_RATES[rateIndex]);
    }

    private static Frame mpeg(byte[] data, int at) {
        int version = (data[at + 1] >> 3) & 0x03;
        int layer = (data[at + 1] >> 1) & 0x03;
        int bitrate = (data[at + 2] >> 4) & 0x0F;
        int rateIndex = (data[at + 2] >> 2) & 0x03;
        if ((data[at + 1] & 0xE0) != 0xE0 || version == RESERVED_VERSION || layer != LAYER_III || bitrate == 0
            || bitrate == 0x0F || rateIndex == 0x03) {
            return null;
        }
        boolean first = version == MPEG1;
        // MPEG-2 halves MPEG-1's sample rates and MPEG-2.5 quarters them.
        int halvings = version == MPEG2 ? 1 : 2;
        int rate = MPEG1_RATES[rateIndex] >> (first ? 0 : halvings);
        int kbps = (first ? MPEG1_KBPS : MPEG2_KBPS)[bitrate];
        int samples = first ? 1_152 : 576;
        int length = samples / 8 * kbps * 1_000 / rate + ((data[at + 2] >> 1) & 0x01);
        return new Frame(length, SECOND * samples / rate);
    }
}
