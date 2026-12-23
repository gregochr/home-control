package org.gregochr.home.sonos.relay;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

/**
 * Takes the ICY metadata blocks out of a stream. After every {@code interval} audio bytes comes one length byte and
 * that many 16-byte units of text. Only {@code StreamTitle} is passed on, cleaned and cut to 200 characters.
 */
final class IcyReader {

    /** The longest title passed on. */
    static final int TITLE_MAX = 200;

    /** Where the two parts of the stream go, in order. */
    interface Sink {

        void audio(byte[] data, int from, int length);

        void title(String title);
    }

    private static final String KEY = "StreamTitle='";
    private static final String END = "';";
    private static final int UNIT = 16;

    private final int interval;
    private final Sink sink;
    private byte[] block;
    private int filled;
    private int untilBlock;

    IcyReader(int interval, Sink sink) {
        this.interval = interval;
        this.sink = sink;
        this.untilBlock = interval;
    }

    void feed(byte[] data, int length) {
        if (interval <= 0) {
            sink.audio(data, 0, length);
            return;
        }
        int at = 0;
        while (at < length) {
            if (block != null) {
                at += metadata(data, at, length);
            } else if (untilBlock > 0) {
                int part = Math.min(untilBlock, length - at);
                sink.audio(data, at, part);
                untilBlock -= part;
                at += part;
            } else {
                int size = (data[at] & 0xFF) * UNIT;
                at++;
                filled = 0;
                // An empty block is over as soon as it is looked at.
                block = new byte[size];
                untilBlock = interval;
            }
        }
    }

    private int metadata(byte[] data, int at, int length) {
        int part = Math.min(block.length - filled, length - at);
        System.arraycopy(data, at, block, filled, part);
        filled += part;
        if (filled == block.length) {
            title(block);
            block = null;
        }
        return part;
    }

    private void title(byte[] bytes) {
        String text = decode(bytes);
        int start = text.indexOf(KEY);
        if (start < 0) {
            return;
        }
        int from = start + KEY.length();
        int to = text.indexOf(END, from);
        if (to >= 0) {
            sink.title(clean(text.substring(from, to)));
        }
    }

    private static String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }
    }

    private static String clean(String title) {
        StringBuilder kept = new StringBuilder();
        title.codePoints().filter(c -> !Character.isISOControl(c)).forEach(kept::appendCodePoint);
        if (kept.length() <= TITLE_MAX) {
            return kept.toString().strip();
        }
        // Never cut a surrogate pair in two.
        int end = Character.isHighSurrogate(kept.charAt(TITLE_MAX - 1)) ? TITLE_MAX - 1 : TITLE_MAX;
        return kept.substring(0, end).strip();
    }
}
