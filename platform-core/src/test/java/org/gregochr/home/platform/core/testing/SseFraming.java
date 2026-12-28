package org.gregochr.home.platform.core.testing;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * What an event-stream frame of the services looks like to the deck: the one definition that the services' own stream
 * tests and the deck-adapter's check of its reader share, so the two sides cannot drift apart by a hand-copied
 * regular expression.
 */
public final class SseFraming {

    /** What the {@code id:} line of a frame must look like: printable ASCII, then {@code -} and the sequence number. */
    public static final String EVENT_ID_REGEX = "[\\x21-\\x7E]{1,128}-[0-9]{1,18}";

    /** {@link #EVENT_ID_REGEX}, compiled. */
    public static final Pattern EVENT_ID = Pattern.compile(EVENT_ID_REGEX);

    /**
     * The opening or a periodic heartbeat as it is written: the heartbeat line exactly as it was before it said the
     * time, then the time on a line of its own, in one frame.
     */
    public static final Pattern HEARTBEAT = Pattern.compile(
        "(?<![^\\n]):heartbeat\\n:ts (\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z)\\n\\n");

    /**
     * One frame of a stream.
     *
     * @param id the {@code id:} value, or null
     * @param data the {@code data:} lines, joined with a line feed as the event-stream format says
     */
    public record Frame(String id, String data) {
    }

    private SseFraming() {
    }

    /**
     * Reads the first event frame (the first block with a {@code data:} line) of a stream's text.
     *
     * @param text what the stream has written so far, which must hold at least one whole frame
     * @return the frame
     * @throws IllegalArgumentException if no whole frame with data is there
     */
    public static Frame firstFrame(String text) {
        for (String block : text.split("\\r?\\n\\r?\\n")) {
            String id = null;
            List<String> data = new ArrayList<>();
            for (String line : block.split("\\r?\\n")) {
                if (line.startsWith("id:")) {
                    id = value(line, "id:");
                } else if (line.startsWith("data:")) {
                    data.add(value(line, "data:"));
                }
            }
            if (!data.isEmpty() && text.contains(block + "\n\n")) {
                return new Frame(id, String.join("\n", data));
            }
        }
        throw new IllegalArgumentException("No whole frame with data in: " + text);
    }

    private static String value(String line, String field) {
        String value = line.substring(field.length());
        return value.startsWith(" ") ? value.substring(1) : value;
    }
}
