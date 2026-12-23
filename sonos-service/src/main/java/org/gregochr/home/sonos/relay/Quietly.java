package org.gregochr.home.sonos.relay;

import java.io.Closeable;
import java.io.IOException;

/** Closes what nothing depends on any more. */
final class Quietly {

    private Quietly() {
    }

    static void close(Closeable closeable) {
        try {
            closeable.close();
        } catch (IOException e) {
            // Closing cannot be retried and nothing depends on it.
        }
    }
}
