package org.gregochr.home.hue.bridge;

import java.time.Duration;

/**
 * Every size and duration of the event-stream loop, so tests can run with small ones. The defaults are PLAN 6.3
 * and 3.6: a buffer of 1,000 events, backoff from 1 s doubling to 60 s and reset after 60 s caught up, and a
 * liveness limit of 60 s.
 *
 * @param bufferSize how many events may be buffered; an overflow restarts the connection
 * @param backoffInitial the first reconnect backoff, before jitter
 * @param backoffMax the longest reconnect backoff, before jitter
 * @param backoffResetAfter how long the stream must have been caught up for the backoff to start again
 * @param progressSlice the longest the loop waits for data or a retry before it records progress again
 * @param livenessLimit how long the loop may go without progress before its liveness check fails
 * @param joinTimeout how long {@code close} waits for the loop's thread to end
 */
public record StreamSettings(int bufferSize, Duration backoffInitial, Duration backoffMax,
        Duration backoffResetAfter, Duration progressSlice, Duration livenessLimit, Duration joinTimeout) {

    private static final int DEFAULT_BUFFER = 1_000;

    /**
     * Checks that every value is positive.
     *
     * @param bufferSize the buffer size
     * @param backoffInitial the first backoff
     * @param backoffMax the longest backoff
     * @param backoffResetAfter the caught-up time that resets the backoff
     * @param progressSlice the longest wait between progress records
     * @param livenessLimit the longest time without progress
     * @param joinTimeout the join bound
     */
    public StreamSettings {
        if (bufferSize <= 0) {
            throw new IllegalArgumentException("bufferSize must be positive: " + bufferSize);
        }
        requirePositive("backoffInitial", backoffInitial);
        requirePositive("backoffMax", backoffMax);
        requirePositive("backoffResetAfter", backoffResetAfter);
        requirePositive("progressSlice", progressSlice);
        requirePositive("livenessLimit", livenessLimit);
        requirePositive("joinTimeout", joinTimeout);
    }

    /**
     * Returns the production values.
     *
     * @return the defaults
     */
    public static StreamSettings defaults() {
        return new StreamSettings(DEFAULT_BUFFER, Duration.ofSeconds(1), Duration.ofSeconds(60),
            Duration.ofSeconds(60), Duration.ofSeconds(10), Duration.ofSeconds(60), Duration.ofSeconds(10));
    }

    private static void requirePositive(String name, Duration value) {
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive: " + value);
        }
    }
}
