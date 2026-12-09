package org.gregochr.home.hue.bridge;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * The clock's ticker, with one trick: the first time a reading reaches a trigger it moves the clock on by a jump, but
 * still returns the reading it took before the jump. The code that took the reading sees the moment just before the
 * jump and its next reading sees the moment after it, so a test can make time pass in the gap between two decisions
 * of the code under test.
 *
 * <p>Readings taken inside a {@link #quietly(Waiter)} wait never trigger it, so a waiter that reads the ticker to
 * record a wait cannot be the one to spring it.
 */
final class ArmedTicker implements LongSupplier {

    private static final ThreadLocal<Boolean> QUIET = ThreadLocal.withInitial(() -> false);

    private final ManualClock clock;
    private final LongSupplier base;
    private final long trigger;
    private final Duration jump;
    private final AtomicBoolean fired = new AtomicBoolean();

    /**
     * Makes the ticker and installs it as the clock's own, reading the clock's epoch nanoseconds.
     *
     * @param clock the clock whose ticker this becomes
     * @param after how far past the clock's reading now the trigger lies
     * @param jump how far the clock moves when the trigger is reached
     */
    ArmedTicker(ManualClock clock, Duration after, Duration jump) {
        this.clock = clock;
        this.base = clock.followingTicker();
        this.trigger = base.getAsLong() + after.toNanos();
        this.jump = jump;
        clock.tickWith(this);
    }

    @Override
    public long getAsLong() {
        long now = base.getAsLong();
        if (!QUIET.get() && now - trigger >= 0 && fired.compareAndSet(false, true)) {
            clock.advance(jump);
        }
        return now;
    }

    /** Wraps a waiter so that the readings it takes while it waits cannot spring the trigger. */
    static Waiter quietly(Waiter waiter) {
        return (condition, deadline) -> {
            QUIET.set(true);
            try {
                return waiter.awaitUntil(condition, deadline);
            } finally {
                QUIET.set(false);
            }
        };
    }
}
