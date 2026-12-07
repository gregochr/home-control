package org.gregochr.home.sonos.testing;

import java.io.IOException;
import java.io.Writer;

/** A writer whose every operation fails, to prove that a writing failure is reported and never swallowed. */
public final class BrokenWriter extends Writer {

    @Override
    public void write(char[] buffer, int offset, int length) throws IOException {
        throw new IOException("broken");
    }

    @Override
    public void flush() throws IOException {
        throw new IOException("broken");
    }

    @Override
    public void close() throws IOException {
        throw new IOException("broken");
    }
}
