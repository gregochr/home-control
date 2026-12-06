package org.gregochr.home.hue.bridge;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * A server-sent events parser, fed raw bytes as they arrive. It splits lines on {@code \n}, {@code \r\n} or a
 * lone {@code \r} (a line end may be split between two chunks), ignores comments and every field but {@code data}
 * and {@code id}, joins multi-line {@code data}, and dispatches an event at each blank line. Lines are split on
 * bytes and decoded one at a time, which is safe because a line-end byte never occurs inside a UTF-8 sequence.
 *
 * <p>An event larger than the cap is dropped and reported by size, never by content. Not thread-safe: one
 * connection's bytes arrive in order on one thread.
 */
final class SseParser {

    /** Where dispatched events go. */
    interface Sink {

        /**
         * One event.
         *
         * @param id the last {@code id:} seen on this stream, or null if none
         * @param data the event's {@code data} lines, joined with {@code \n}
         */
        void event(String id, String data);

        /**
         * An event was dropped because it was over the cap.
         *
         * @param bytes how many bytes it took
         */
        void tooLarge(long bytes);
    }

    private final long maxEventBytes;
    private final Sink sink;
    private final ByteArrayOutputStream line = new ByteArrayOutputStream();
    private final StringBuilder data = new StringBuilder();
    private String lastId;
    private boolean hasData;
    private boolean skipLineFeed;
    private boolean discarding;
    private int lineBytes;
    private long eventBytes;

    SseParser(long maxEventBytes, Sink sink) {
        this.maxEventBytes = maxEventBytes;
        this.sink = sink;
    }

    void feed(ByteBuffer chunk) {
        while (chunk.hasRemaining()) {
            accept(chunk.get());
        }
    }

    private void accept(byte value) {
        if (skipLineFeed) {
            skipLineFeed = false;
            if (value == '\n') {
                return;
            }
        }
        if (value == '\r') {
            skipLineFeed = true;
            endLine();
        } else if (value == '\n') {
            endLine();
        } else {
            lineBytes++;
            eventBytes++;
            if (eventBytes > maxEventBytes) {
                discarding = true;
                line.reset();
                data.setLength(0);
            }
            if (!discarding) {
                line.write(value);
            }
        }
    }

    private void endLine() {
        boolean blank = lineBytes == 0;
        lineBytes = 0;
        if (blank) {
            dispatch();
        } else if (!discarding) {
            field(line.toString(StandardCharsets.UTF_8));
        }
        line.reset();
    }

    private void field(String text) {
        if (text.charAt(0) == ':') {
            return;
        }
        int colon = text.indexOf(':');
        String name = colon < 0 ? text : text.substring(0, colon);
        String value = colon < 0 ? "" : text.substring(colon + 1);
        if (value.startsWith(" ")) {
            value = value.substring(1);
        }
        if ("data".equals(name)) {
            data.append(value).append('\n');
            hasData = true;
        } else if ("id".equals(name)) {
            lastId = value;
        }
    }

    private void dispatch() {
        if (discarding) {
            sink.tooLarge(eventBytes);
        } else if (hasData) {
            sink.event(lastId, data.substring(0, data.length() - 1));
        }
        data.setLength(0);
        hasData = false;
        discarding = false;
        eventBytes = 0;
    }
}
