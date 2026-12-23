package org.gregochr.home.sonos.relay;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Generated MP3 and ADTS frames with distinct contents, and the ICY coding of a stream. No recorded audio. */
final class Frames {

    /** The two codecs, each with one fixed frame length and playing time. */
    enum Codec {
        /** ADTS at 16 kHz: 64 ms a frame. */
        AAC(200, 64_000_000L),
        /** MPEG-2 layer III, 64 kbit/s at 16 kHz: 36 ms a frame. */
        MP3(288, 36_000_000L);

        private final int length;
        private final long nanos;

        Codec(int length, long nanos) {
            this.length = length;
            this.nanos = nanos;
        }

        int length() {
            return length;
        }

        long nanos() {
            return nanos;
        }

        byte[] header() {
            if (this == AAC) {
                return adtsHeader(8, length);
            }
            return new byte[] {(byte) 0xFF, (byte) 0xF3, (byte) 0x88, 0, 0, 0, 0};
        }
    }

    private Frames() {
    }

    static byte[] adtsHeader(int rateIndex, int length) {
        return new byte[] {(byte) 0xFF, (byte) 0xF1, (byte) (0x40 | rateIndex << 2),
            (byte) (0x80 | length >> 11 & 3), (byte) (length >> 3), (byte) ((length & 7) << 5 | 0x1F), (byte) 0xFC};
    }

    /** Frames whose bodies differ from frame to frame; no body byte is 0xFF, so no false header can appear. */
    static byte[] audio(Codec codec, long seed, int count) {
        Random random = new Random(seed);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int frame = 0; frame < count; frame++) {
            byte[] bytes = new byte[codec.length];
            random.nextBytes(bytes);
            for (int at = 0; at < bytes.length; at++) {
                bytes[at] &= 0x7F;
            }
            System.arraycopy(codec.header(), 0, bytes, 0, codec.header().length);
            out.writeBytes(bytes);
        }
        return out.toByteArray();
    }

    /** Digital silence: the same frame over and over. */
    static byte[] silence(Codec codec, int count) {
        byte[] frame = new byte[codec.length];
        System.arraycopy(codec.header(), 0, frame, 0, codec.header().length);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int at = 0; at < count; at++) {
            out.writeBytes(frame);
        }
        return out.toByteArray();
    }

    static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    static byte[] slice(byte[] data, int from, int to) {
        return Arrays.copyOfRange(data, from, to);
    }

    static List<byte[]> chunks(byte[] data, int size) {
        List<byte[]> parts = new ArrayList<>();
        for (int at = 0; at < data.length; at += size) {
            parts.add(slice(data, at, Math.min(data.length, at + size)));
        }
        return parts;
    }

    /** The stream with a title block after every {@code interval} audio bytes; a null title is an empty block. */
    static byte[] icy(byte[] audio, int interval, String title) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int at = 0; at < audio.length; at += interval) {
            out.write(audio, at, Math.min(interval, audio.length - at));
            if (at + interval <= audio.length) {
                out.writeBytes(block(title == null ? null : "StreamTitle='" + title + "';StreamUrl='x';"));
            }
        }
        return out.toByteArray();
    }

    static byte[] block(String text) {
        if (text == null) {
            return new byte[] {0};
        }
        byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] block = new byte[1 + (bytes.length + 15) / 16 * 16];
        block[0] = (byte) ((block.length - 1) / 16);
        System.arraycopy(bytes, 0, block, 1, bytes.length);
        return block;
    }
}
