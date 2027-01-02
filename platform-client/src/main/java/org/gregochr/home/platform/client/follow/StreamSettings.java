package org.gregochr.home.platform.client.follow;

import java.time.Duration;
import java.util.Objects;

/**
 * Every size and duration of one event-stream loop, so tests can run with small ones. The defaults are STEP-5's
 * (5a, "Configuration"): connect 2 s, response headers 5 s, join 5 s, idle 45 s, fresh 30 s, backoff 1 s doubling to
 * 30 s and reset after 60 s caught up, a 1 MiB event and a 120 s liveness limit.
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
 * @param maxEventBytes the largest event the parser accepts, and the most characters its payload may have
 * @param reading how much of each event is read
 */
public record StreamSettings(Duration connectTimeout, Duration headersTimeout, Duration joinTimeout,
        Duration idleTimeout, Duration idleCheckPeriod, Duration freshWindow, Duration backoffInitial,
        Duration backoffMax, Duration backoffResetAfter, Duration progressSlice, Duration livenessLimit,
        long maxEventBytes, EventReading reading) {

    private static final long MIB = 1_048_576L;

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
        Objects.requireNonNull(reading, "reading");
    }

    /**
     * Settings that read each event whole, to the usual depth.
     *
     * @param connectTimeout as the component
     * @param headersTimeout as the component
     * @param joinTimeout as the component
     * @param idleTimeout as the component
     * @param idleCheckPeriod as the component
     * @param freshWindow as the component
     * @param backoffInitial as the component
     * @param backoffMax as the component
     * @param backoffResetAfter as the component
     * @param progressSlice as the component
     * @param livenessLimit as the component
     * @param maxEventBytes as the component
     */
    public StreamSettings(Duration connectTimeout, Duration headersTimeout, Duration joinTimeout,
            Duration idleTimeout, Duration idleCheckPeriod, Duration freshWindow, Duration backoffInitial,
            Duration backoffMax, Duration backoffResetAfter, Duration progressSlice, Duration livenessLimit,
            long maxEventBytes) {
        this(connectTimeout, headersTimeout, joinTimeout, idleTimeout, idleCheckPeriod, freshWindow, backoffInitial,
            backoffMax, backoffResetAfter, progressSlice, livenessLimit, maxEventBytes, EventReading.CHECKED);
    }

    /**
     * These settings, reading events another way.
     *
     * @param other how much of each event to read
     * @return the settings
     */
    public StreamSettings withReading(EventReading other) {
        return new StreamSettings(connectTimeout, headersTimeout, joinTimeout, idleTimeout, idleCheckPeriod,
            freshWindow, backoffInitial, backoffMax, backoffResetAfter, progressSlice, livenessLimit, maxEventBytes,
            other);
    }

    /**
     * Returns the production values.
     *
     * @return the defaults
     */
    public static StreamSettings defaults() {
        return new StreamSettings(Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(5),
            Duration.ofSeconds(45), Duration.ofSeconds(1), Duration.ofSeconds(30), Duration.ofSeconds(1),
            Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofSeconds(10), Duration.ofSeconds(120), MIB);
    }

    private static void requirePositive(String name, Duration value) {
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive: " + value);
        }
    }
}
