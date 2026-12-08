package org.gregochr.home.deck.events;

import java.time.Duration;

/**
 * Every size and duration of one event-stream loop, so tests can run with small ones. The defaults are STEP-5's
 * (5a, "Configuration"): connect 2 s, response headers 5 s, join 5 s, idle 45 s, fresh 30 s, backoff 1 s doubling to
 * 30 s and reset after 60 s caught up, a 1 MiB event, 1,000 kept resources and a 120 s liveness limit.
 *
 * @param connectTimeout how long the HTTP client waits to connect
 * @param headersTimeout how long the response headers may take, in real time
 * @param joinTimeout how long a cancelled connection is waited for before the loop warns and waits again
 * @param idleTimeout how long a connection may be silent (no event, no comment) before it is closed
 * @param idleCheckPeriod how often silence is checked
 * @param freshWindow how recent the last activity must be for the stream to count as fresh
 * @param backoffInitial the first reconnect delay, before jitter
 * @param backoffMax the longest reconnect delay, before jitter, and the cap a {@code Retry-After} is held to
 * @param backoffResetAfter how long a connection must stay caught up for the backoff to start again
 * @param progressSlice the longest the loop waits before it records progress again
 * @param livenessLimit how long the loop may go without progress before its liveness check fails
 * @param maxEventBytes the largest event the parser accepts
 * @param maxResources the most resources a mirror keeps
 */
public record StreamSettings(Duration connectTimeout, Duration headersTimeout, Duration joinTimeout,
        Duration idleTimeout, Duration idleCheckPeriod, Duration freshWindow, Duration backoffInitial,
        Duration backoffMax, Duration backoffResetAfter, Duration progressSlice, Duration livenessLimit,
        long maxEventBytes, int maxResources) {

    private static final long MIB = 1_048_576L;
    private static final int DEFAULT_RESOURCES = 1_000;

    /**
     * Checks that every value is positive.
     *
     * @throws IllegalArgumentException naming the value that is not
     */
    public StreamSettings {
        requirePositive("connectTimeout", connectTimeout);
        requirePositive("headersTimeout", headersTimeout);
        requirePositive("joinTimeout", joinTimeout);
        requirePositive("idleTimeout", idleTimeout);
        requirePositive("idleCheckPeriod", idleCheckPeriod);
        requirePositive("freshWindow", freshWindow);
        requirePositive("backoffInitial", backoffInitial);
        requirePositive("backoffMax", backoffMax);
        requirePositive("backoffResetAfter", backoffResetAfter);
        requirePositive("progressSlice", progressSlice);
        requirePositive("livenessLimit", livenessLimit);
        if (maxEventBytes <= 0) {
            throw new IllegalArgumentException("maxEventBytes must be positive: " + maxEventBytes);
        }
        if (maxResources <= 0) {
            throw new IllegalArgumentException("maxResources must be positive: " + maxResources);
        }
    }

    /**
     * Returns the production values.
     *
     * @return the defaults
     */
    public static StreamSettings defaults() {
        return new StreamSettings(Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(5),
            Duration.ofSeconds(45), Duration.ofSeconds(1), Duration.ofSeconds(30), Duration.ofSeconds(1),
            Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofSeconds(10), Duration.ofSeconds(120), MIB,
            DEFAULT_RESOURCES);
    }

    private static void requirePositive(String name, Duration value) {
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive: " + value);
        }
    }
}
