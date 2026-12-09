package org.gregochr.home.platform.core.time;

import java.time.Duration;
import java.util.Objects;
import java.util.random.RandomGenerator;

/**
 * How long to wait before a retry: the first delay, then double each time up to the longest, each jittered by
 * plus or minus 20% with the injected random source.
 */
public final class Backoff {

    private static final double JITTER = 0.2;

    private final Duration initial;
    private final Duration max;
    private final RandomGenerator random;

    /**
     * Creates a backoff.
     *
     * @param initial the first delay
     * @param max the longest delay before jitter
     * @param random the jitter's source
     * @throws NullPointerException if any argument is null
     * @throws IllegalArgumentException if {@code initial} or {@code max} is zero or negative
     */
    public Backoff(Duration initial, Duration max, RandomGenerator random) {
        this.initial = positive(initial, "initial");
        this.max = positive(max, "max");
        this.random = Objects.requireNonNull(random, "random");
    }

    private static Duration positive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("The " + name + " delay must be positive: " + value);
        }
        return value;
    }

    /**
     * Returns the delay before retry number {@code attempt}.
     *
     * @param attempt zero for the first retry
     * @return the jittered delay
     */
    public Duration delay(int attempt) {
        long ceiling = max.toNanos();
        long base = Math.min(initial.toNanos(), ceiling);
        for (int doubling = 0; doubling < attempt && base < ceiling; doubling++) {
            base = base > ceiling / 2 ? ceiling : base * 2;
        }
        double factor = 1 + (random.nextDouble() * 2 - 1) * JITTER;
        return Duration.ofNanos(Math.round(base * factor));
    }
}
