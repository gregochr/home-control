package org.gregochr.home.hue.bridge;

import java.time.Duration;

/**
 * Every duration and size the bridge client uses, so tests can run with small ones. The defaults are PLAN 3.3 and
 * 6.2: connect 2 s, request 5 s, 429 retries for 5 s after the first attempt (starting at 250 ms, doubling to
 * 2 s), and bodies up to 4 MiB.
 *
 * @param connect the connect timeout of both HTTP clients
 * @param request one call's overall deadline, body included
 * @param retryBudget how long after a call's first attempt a 429 is still retried
 * @param backoffInitial the first 429 backoff, before jitter
 * @param backoffMax the longest 429 backoff, before jitter
 * @param maxBodyBytes the most response bytes a call reads
 */
public record BridgeTimings(Duration connect, Duration request, Duration retryBudget, Duration backoffInitial,
        Duration backoffMax, long maxBodyBytes) {

    private static final long DEFAULT_MAX_BODY_BYTES = 4L * 1024 * 1024;

    /**
     * Checks that every value is positive.
     *
     * @param connect the connect timeout
     * @param request the request deadline
     * @param retryBudget the 429 retry budget
     * @param backoffInitial the first 429 backoff
     * @param backoffMax the longest 429 backoff
     * @param maxBodyBytes the body cap
     */
    public BridgeTimings {
        requirePositive("connect", connect);
        requirePositive("request", request);
        requirePositive("retryBudget", retryBudget);
        requirePositive("backoffInitial", backoffInitial);
        requirePositive("backoffMax", backoffMax);
        if (maxBodyBytes <= 0) {
            throw new IllegalArgumentException("maxBodyBytes must be positive: " + maxBodyBytes);
        }
    }

    /**
     * Returns the production values.
     *
     * @return the defaults
     */
    public static BridgeTimings defaults() {
        return new BridgeTimings(Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(5),
            Duration.ofMillis(250), Duration.ofSeconds(2), DEFAULT_MAX_BODY_BYTES);
    }

    private static void requirePositive(String name, Duration value) {
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive: " + value);
        }
    }
}
