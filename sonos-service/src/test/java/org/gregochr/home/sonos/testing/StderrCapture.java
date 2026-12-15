package org.gregochr.home.sonos.testing;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * Captures what is written to {@code System.err} while it is open, for a test of "this never reaches stderr" (an
 * uncaught exception on a thread prints there). It restores the stream on close.
 */
public final class StderrCapture implements AutoCloseable {

    private final PrintStream previous = System.err;
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

    /** Starts capturing. */
    public StderrCapture() {
        System.setErr(new PrintStream(bytes, true, StandardCharsets.UTF_8));
    }

    /**
     * What was written so far.
     *
     * @return the text
     */
    public String text() {
        return bytes.toString(StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        System.setErr(previous);
    }
}
