package org.gregochr.home.deck.events;

import java.time.Duration;
import java.time.Instant;

import org.gregochr.home.platform.core.liveness.Liveness;

/**
 * When a stream loop last made progress, and whether that is too long ago. The loop records progress whenever it
 * connects, hears something, starts a backoff wait or finishes a slice of one; a loop that is not running (not yet
 * started, or stopped) is never failing.
 */
final class LoopProgress {

    private final StreamEnvironment environment;
    private final Duration limit;
    private final String name;
    private volatile Instant last;

    LoopProgress(StreamEnvironment environment, Duration limit, String name) {
        this.environment = environment;
        this.limit = limit;
        this.name = name;
        this.last = environment.clock().instant();
    }

    /** Records progress now. */
    void touch() {
        last = environment.clock().instant();
    }

    /**
     * Judges the loop.
     *
     * @param running whether the loop is started and not stopped
     * @return OK unless it is running and has made no progress for longer than the limit
     */
    Liveness check(boolean running) {
        if (!running) {
            return Liveness.OK;
        }
        Duration idle = Duration.between(last, environment.clock().instant());
        if (idle.compareTo(limit) <= 0) {
            return Liveness.OK;
        }
        return Liveness.failing("the " + name + " stream loop has made no progress for " + idle.toSeconds() + " s");
    }
}
