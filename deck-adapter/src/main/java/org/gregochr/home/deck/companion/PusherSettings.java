package org.gregochr.home.deck.companion;

import java.time.Duration;

/**
 * Every duration of the pusher, so tests can run with small ones (STEP-5 5b): the spacing between the starts of two
 * requests (50 ms), each request's overall deadline (2 s), the backoff after Companion stops answering (1 s doubling
 * to 30 s), the period of the full re-push, and the shutdown push's budget (2 s) with the grace its caller waits on
 * top of it.
 *
 * @param spacing the least time between the starts of two requests
 * @param pushDeadline each request's overall deadline, body included
 * @param backoffInitial the first wait after Companion stops answering, before jitter
 * @param backoffMax the longest wait, before jitter
 * @param resyncPeriod how often every variable is sent again from the cache
 * @param shutdownBudget the time the shutdown push has altogether
 * @param shutdownGrace how long beyond the budget a caller waits for the worker before it interrupts it
 */
public record PusherSettings(Duration spacing, Duration pushDeadline, Duration backoffInitial,
        Duration backoffMax, Duration resyncPeriod, Duration shutdownBudget, Duration shutdownGrace) {

    private static final Duration DEFAULT_SPACING = Duration.ofMillis(50);
    private static final Duration PUSH_DEADLINE = Duration.ofSeconds(2);
    private static final Duration BACKOFF_INITIAL = Duration.ofSeconds(1);
    private static final Duration BACKOFF_MAX = Duration.ofSeconds(30);
    private static final Duration SHUTDOWN_BUDGET = Duration.ofSeconds(2);
    private static final Duration SHUTDOWN_GRACE = Duration.ofSeconds(2);

    /**
     * Checks that every value is positive.
     *
     * @throws IllegalArgumentException naming the value that is not
     */
    public PusherSettings {
        requirePositive("spacing", spacing);
        requirePositive("pushDeadline", pushDeadline);
        requirePositive("backoffInitial", backoffInitial);
        requirePositive("backoffMax", backoffMax);
        requirePositive("resyncPeriod", resyncPeriod);
        requirePositive("shutdownBudget", shutdownBudget);
        requirePositive("shutdownGrace", shutdownGrace);
    }

    /**
     * Returns the production values.
     *
     * @param resyncPeriod {@code deck.resync-period}
     * @return the defaults with that resync period
     */
    public static PusherSettings defaults(Duration resyncPeriod) {
        return new PusherSettings(DEFAULT_SPACING, PUSH_DEADLINE, BACKOFF_INITIAL, BACKOFF_MAX, resyncPeriod,
            SHUTDOWN_BUDGET, SHUTDOWN_GRACE);
    }

    private static void requirePositive(String name, Duration value) {
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive: " + value);
        }
    }
}
