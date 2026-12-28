package org.gregochr.home.sonos.room;

import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * Whether speakers can reach the relay at all: it is unreachable for a time when speakers have missed it and none has
 * ever connected. Not thread-safe: {@link RelayDirectory} guards it.
 */
final class Reachability {

    private final LongSupplier ticker;
    private boolean everConnected;
    private int misses;
    private Deadline unreachableUntil;

    Reachability(LongSupplier ticker) {
        this.ticker = ticker;
    }

    /** Counts a miss, and says whether that made the relay unreachable. */
    boolean missed() {
        if (everConnected) {
            return false;
        }
        misses++;
        if (misses < RelayDirectory.MISSES_MOST) {
            return false;
        }
        misses = 0;
        unreachableUntil = Deadline.after(ticker, RelayDirectory.UNREACHABLE_FOR);
        return true;
    }

    void connected() {
        everConnected = true;
        misses = 0;
        unreachableUntil = null;
    }

    boolean unreachable() {
        return unreachableUntil != null && !unreachableUntil.hasPassed();
    }
}
