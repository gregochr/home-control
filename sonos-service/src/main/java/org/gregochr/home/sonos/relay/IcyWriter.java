package org.gregochr.home.sonos.relay;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** Puts ICY metadata blocks back into one listener's audio, at that listener's own count of bytes. */
final class IcyWriter {

    private static final int UNIT = 16;

    private final int interval;
    private int untilBlock;
    private String sent = "";

    IcyWriter(int interval) {
        this.interval = interval;
        this.untilBlock = interval;
    }

    /** Returns the audio with any blocks that fall inside it. A title is sent once, when it changes. */
    byte[] wrap(byte[] audio, String title) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(audio.length + UNIT);
        int at = 0;
        while (at < audio.length) {
            int part = Math.min(untilBlock, audio.length - at);
            out.write(audio, at, part);
            at += part;
            untilBlock -= part;
            if (untilBlock == 0) {
                block(out, title);
                untilBlock = interval;
            }
        }
        return out.toByteArray();
    }

    private void block(ByteArrayOutputStream out, String title) {
        if (title.equals(sent)) {
            out.write(0);
            return;
        }
        sent = title;
        byte[] text = ("StreamTitle='" + title.replace("';", "' ;") + "';").getBytes(StandardCharsets.UTF_8);
        int units = (text.length + UNIT - 1) / UNIT;
        out.write(units);
        out.writeBytes(text);
        out.writeBytes(new byte[units * UNIT - text.length]);
    }
}
