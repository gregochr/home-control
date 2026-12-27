package org.gregochr.home.music.apple;

import java.net.URI;
import java.time.Duration;

import org.gregochr.home.platform.core.http.Exchange;

/** One GET to Apple. {@link HttpAppleTransport} is the real one; no test calls Apple. */
public interface AppleTransport extends AutoCloseable {

    /**
     * Reads one address, once.
     *
     * @param uri the address
     * @param limit how long it may take, body included
     * @return what came of it
     * @throws InterruptedException if the thread is interrupted
     */
    Exchange get(URI uri, Duration limit) throws InterruptedException;

    @Override
    default void close() {
        // nothing to release
    }
}
