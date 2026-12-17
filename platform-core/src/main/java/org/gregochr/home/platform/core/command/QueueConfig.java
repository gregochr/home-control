package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.Objects;

/**
 * The queue's tunable timings.
 *
 * @param maxRun the execution deadline given to each command; a liveness signal only, never an interrupt
 * @param settleTimeout how long a succeeded command's result stays in {@code desired} without a matching report
 */
public record QueueConfig(Duration maxRun, Duration settleTimeout) {

    /** The defaults: 30 s and 3 s. */
    public static final QueueConfig DEFAULT = new QueueConfig(Duration.ofSeconds(30), Duration.ofSeconds(3));

    /** How much later than {@code max-run} a command may be before liveness fails. */
    static final Duration LIVENESS_MARGIN = Duration.ofSeconds(30);

    /**
     * Checks that both durations are positive.
     *
     * @throws NullPointerException if either is null
     * @throws IllegalArgumentException if either is zero or negative
     */
    public QueueConfig {
        Objects.requireNonNull(maxRun, "maxRun");
        Objects.requireNonNull(settleTimeout, "settleTimeout");
        if (maxRun.isZero() || maxRun.isNegative() || settleTimeout.isZero() || settleTimeout.isNegative()) {
            throw new IllegalArgumentException("Durations must be positive: " + maxRun + ", " + settleTimeout);
        }
    }

    /**
     * Returns how long a command may run, or the head may wait, before liveness fails.
     *
     * @return {@code maxRun} plus 30 s
     */
    public Duration livenessLimit() {
        return maxRun.plus(LIVENESS_MARGIN);
    }
}
