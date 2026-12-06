package org.gregochr.home.hue.bridge;

import java.time.Duration;
import java.util.random.RandomGenerator;

/**
 * How long to wait after the bridge answers 429: the first delay, then double each time up to the longest, each
 * jittered by plus or minus 20% with the injected random source.
 */
final class RateLimitBackoff {

    private static final double JITTER = 0.2;

    private final Duration initial;
    private final Duration max;
    private final RandomGenerator random;

    RateLimitBackoff(Duration initial, Duration max, RandomGenerator random) {
        this.initial = initial;
        this.max = max;
        this.random = random;
    }

    /**
     * Returns the delay before retry number {@code attempt}.
     *
     * @param attempt zero for the first retry
     * @return the jittered delay
     */
    Duration delay(int attempt) {
        long ceiling = max.toNanos();
        long base = Math.min(initial.toNanos(), ceiling);
        for (int doubling = 0; doubling < attempt && base < ceiling; doubling++) {
            base = base > ceiling / 2 ? ceiling : base * 2;
        }
        double factor = 1 + (random.nextDouble() * 2 - 1) * JITTER;
        return Duration.ofNanos(Math.round(base * factor));
    }
}
