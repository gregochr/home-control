package org.gregochr.home.sonos.upnp;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

/** The bounded line reader of the clients that talk to outside hosts. */
final class HttpLines {

    private static final int CARRIAGE_RETURN = '\r';
    private static final int LINE_FEED = '\n';

    private HttpLines() {
    }

    /**
     * Reads one line ending in CRLF.
     *
     * @return the line without its end, or null if it has a bare LF or CR or is longer than the limit
     * @throws EOFException if the stream ends first
     * @throws IOException if the stream fails
     */
    static String read(InputStream in, int limit) throws IOException {
        StringBuilder line = new StringBuilder();
        while (true) {
            int next = in.read();
            if (next < 0) {
                throw new EOFException("Answer cut short");
            }
            if (next == LINE_FEED) {
                return null;
            }
            if (next == CARRIAGE_RETURN) {
                int after = in.read();
                if (after < 0) {
                    throw new EOFException("Answer cut short");
                }
                return after == LINE_FEED ? line.toString() : null;
            }
            if (line.length() >= limit) {
                return null;
            }
            line.append((char) next);
        }
    }
}
