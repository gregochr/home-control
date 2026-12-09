package org.gregochr.home.platform.core.testing;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * A monotonic ticker that only moves when a test says so, and only forwards. It is independent of any
 * {@link ManualClock}, so a test can step the wall clock either way while the ticker advances normally. It is
 * thread-safe. A clock can take it over with {@link ManualClock#coupleTicker(ManualTicker)}, after which it moves
 * with that clock's {@code advance} and not on its own.
 */
public final class ManualTicker implements LongSupplier {

    private final AtomicLong nanos;
    private final AtomicReference<LongSupplier> driver = new AtomicReference<>();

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
     * @throws IllegalStateException if a clock has taken the ticker over: advance that clock instead
     */
    public void advance(Duration amount) {
        if (driver.get() != null) {
            throw new IllegalStateException("This ticker is driven by a clock; advance the clock instead");
        }
        if (amount.isNegative()) {
            throw new IllegalArgumentException("A ticker does not run backwards: " + amount);
        }
        nanos.addAndGet(amount.toNanos());
    }

    /** Hands the readings to a clock that moves this ticker together with its own instant. */
    void drivenBy(LongSupplier source) {
        driver.set(source);
    }

    @Override
    public long getAsLong() {
        LongSupplier source = driver.get();
        return source != null ? source.getAsLong() : nanos.get();
    }
}
