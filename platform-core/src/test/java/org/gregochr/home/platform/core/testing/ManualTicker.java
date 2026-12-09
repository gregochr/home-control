package org.gregochr.home.platform.core.testing;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * A monotonic ticker that only moves when a test says so, and only forwards. It is independent of any
 * {@link ManualClock}, so a test can step the wall clock either way while the ticker advances normally. It is
 * thread-safe.
 */
public final class ManualTicker implements LongSupplier {

    private final AtomicLong nanos;

    /** Creates a ticker at an arbitrary, non-zero reading, so code that mistakes a tick for "unset" is caught. */
    public ManualTicker() {
        this(7_000_000_000L);
    }

    /**
     * Creates a ticker.
     *
     * @param start the first reading, in nanoseconds
     */
    public ManualTicker(long start) {
        this.nanos = new AtomicLong(start);
    }

    /**
     * Moves the ticker forward.
     *
     * @param amount how far; never negative
     */
    public void advance(Duration amount) {
        if (amount.isNegative()) {
            throw new IllegalArgumentException("A ticker does not run backwards: " + amount);
        }
        nanos.addAndGet(amount.toNanos());
    }

    @Override
    public long getAsLong() {
        return nanos.get();
    }
}
