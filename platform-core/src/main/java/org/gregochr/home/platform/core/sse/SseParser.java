package org.gregochr.home.platform.core.sse;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * A server-sent events parser, fed raw bytes as they arrive. It splits lines on {@code \n}, {@code \r\n} or a
 * lone {@code \r} (a line end may be split between two chunks), reports comment lines to the sink, ignores every
 * field but {@code data} and {@code id}, joins multi-line {@code data}, and dispatches an event at each blank
 * line. Lines are split on
 * bytes and decoded one at a time, which is safe because a line-end byte never occurs inside a UTF-8 sequence.
 *
 * <p>The {@code id} passed with each event is the <b>last {@code id:} seen on the stream</b>, reused by later
 * events that have none (the SSE spec's "last event ID buffer"); that is what a client sends back as
 * {@code Last-Event-ID}. It is null only until the first {@code id:} line.
 *
 * <p>An event larger than the cap is dropped and reported by size, never by content. Comment lines are not part of
 * an event: their bytes do not count towards the cap (a long heartbeat run never fails the event after it), and a
 * comment longer than the cap is reported cut to it. Not thread-safe: one
 * connection's bytes arrive in order on one thread.
 */
public final class SseParser {

    /** Where dispatched events go. */
    public interface Sink {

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

        /**
         * A comment line (one starting with {@code :}) arrived, so a client can count a heartbeat as activity.
         * Called as the line ends, also between events. The default does nothing. A comment inside an event that
         * is being dropped for its size is not reported.
         *
         * @param text the comment, without its leading colon
         */
        default void comment(String text) {
        }
    }

    private final long maxEventBytes;
    private final Sink sink;
    private final ByteArrayOutputStream line = new ByteArrayOutputStream();
    private final StringBuilder data = new StringBuilder();
    private String lastId;
    private boolean hasData;
    private boolean skipLineFeed;
    private boolean discarding;
    private boolean comment;
    private boolean lineStarted;
    private long eventBytes;

    /**
     * Creates a parser.
     *
     * @param maxEventBytes the most bytes one event may take, lines and their ends together
     * @param sink where events, comments and oversize reports go
     */
    public SseParser(long maxEventBytes, Sink sink) {
        this.maxEventBytes = maxEventBytes;
        this.sink = sink;
    }

    /**
     * Reads the next bytes of the stream.
     *
     * @param chunk the bytes, consumed whole
     */
    public void feed(ByteBuffer chunk) {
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
        } else if (!lineStarted && value == ':') {
            comment = true;
            lineStarted = true;
            keepCommentByte(value);
        } else if (comment) {
            lineStarted = true;
            keepCommentByte(value);
        } else {
            lineStarted = true;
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

    /**
     * A comment is not part of any event, so its bytes never count towards the next event's size. The text kept
     * for the sink is cut at the cap, so one endless comment line cannot grow the buffer.
     */
    private void keepCommentByte(byte value) {
        if (!discarding && line.size() <= maxEventBytes) {
            line.write(value);
        }
    }

    private void endLine() {
        boolean blank = !lineStarted;
        lineStarted = false;
        comment = false;
        if (blank) {
            dispatch();
        } else if (!discarding) {
            field(line.toString(StandardCharsets.UTF_8));
        }
        line.reset();
    }

    private void field(String text) {
        if (text.charAt(0) == ':') {
            sink.comment(text.substring(1));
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
