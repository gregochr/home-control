package org.gregochr.home.platform.client.follow;

import java.time.Duration;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * When a stream loop last made progress, and whether that is too long ago. The loop records progress whenever it
 * connects, hears something, starts a backoff wait or finishes a slice of one; a loop that is not running (not yet
 * started, or stopped) is never failing. Time is measured on the monotonic ticker, so a step of the wall clock
 * cannot fail a healthy loop or hide a stuck one.
 */
final class LoopProgress {

    private final LongSupplier ticker;
    private final long limitNanos;
    private final String name;
    private volatile long last;

    LoopProgress(StreamEnvironment environment, Duration limit, String name) {
        this.ticker = environment.ticker();
        this.limitNanos = Ticker.nanos(limit);
        this.name = name;
        this.last = ticker.getAsLong();
    }

    /** Records progress now. */
    void touch() {
        last = ticker.getAsLong();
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
        long idle = ticker.getAsLong() - last;
        if (idle <= limitNanos) {
            return Liveness.OK;
        }
        return Liveness.failing("the " + name + " stream loop has made no progress for "
            + Duration.ofNanos(idle).toSeconds() + " s");
    }
}
