package org.gregochr.home.platform.core.time;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * The monotonic seam: a {@link LongSupplier} of nanoseconds that only ever moves forward, used for every elapsed
 * time and deadline. The wall {@link Clock} jumps (NTP steps, a manual change, a VM resume), so it is kept for
 * timestamps that people read and never for measuring how long something took. Only differences between two
 * readings mean anything.
 */
public final class Ticker {

    private static final LongSupplier SYSTEM = System::nanoTime;

    private Ticker() {
    }

    /**
     * Returns the real monotonic source, {@link System#nanoTime()}. It is one shared instance, so deadlines made on
     * it can be compared with each other.
     *
     * @return the system ticker
     */
    public static LongSupplier system() {
        return SYSTEM;
    }

    /**
     * Converts a duration to nanoseconds, saturating at half the range of a {@code long} (about 146 years) instead
     * of throwing, so adding it to a reading cannot overflow.
     *
     * @param duration the duration
     * @return its nanoseconds, between {@code Long.MIN_VALUE / 2} and {@code Long.MAX_VALUE / 2}
     */
    public static long nanos(Duration duration) {
        long half = Long.MAX_VALUE / 2;
        try {
            return Math.max(-half, Math.min(half, duration.toNanos()));
        } catch (ArithmeticException e) {
            return duration.isNegative() ? -half : half;
        }
    }

    /**
     * Returns the ticker that goes with a clock. For the system clock it is {@link #system()}, so production
     * measures elapsed time monotonically. A clock that is anything else (a test's manual or fixed clock) is the
     * only notion of time its owner has, so the ticker follows it: moving that clock moves the ticker, which keeps
     * a test that drives time through the clock working. Tests that need the two to disagree pass their own ticker.
     *
     * <p><b>For tests and for the constructors that take only a clock.</b> A service that supplies a clock of its
     * own (one that is offset or ticks in steps) must also supply a ticker: a ticker that follows such a clock is
     * wall-clock time again. The starter wires one bean for it. Readings that do not fit in a {@code long} saturate
     * (at about 146 years either side of the epoch) instead of throwing.
     *
     * @param clock the platform's clock
     * @return a ticker for it
     */
    public static LongSupplier forClock(Clock clock) {
        Objects.requireNonNull(clock, "clock");
        if (clock.withZone(ZoneOffset.UTC).equals(Clock.systemUTC())) {
            return system();
        }
        return () -> followed(clock.instant());
    }

    private static long followed(Instant now) {
        long half = Long.MAX_VALUE / 2;
        try {
            long nanos = Math.addExact(Math.multiplyExact(now.getEpochSecond(), 1_000_000_000L), now.getNano());
            return Math.max(-half, Math.min(half, nanos));
        } catch (ArithmeticException e) {
            return now.getEpochSecond() < 0 ? -half : half;
        }
    }
}
