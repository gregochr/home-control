package org.gregochr.home.platform.core.command;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import tools.jackson.databind.JsonNode;

/**
 * What a ramp request may ask of time, checked at intake against the platform's wall clock (STEP-9 2.1): a
 * {@code startAt} at most {@code maxLead} ahead and at most {@code maxDuration} behind, and a {@code durationMs} up to
 * {@code maxDuration}. It is the one reader of the wall clock for that judgement, and it only decides whether a
 * client's instant is allowed; every wait a ramp makes is on the ticker.
 */
public final class RampWindow {

    private final Clock clock;
    private final Duration maxLead;
    private final Duration maxDuration;

    /**
     * Creates the window.
     *
     * @param clock the platform's wall clock, the one {@link RampClock} converts with
     * @param maxLead how far ahead a ramp may start
     * @param maxDuration how long a ramp may last, and how far behind its start may be
     * @throws NullPointerException if a part is null
     */
    public RampWindow(Clock clock, Duration maxLead, Duration maxDuration) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.maxLead = Objects.requireNonNull(maxLead, "maxLead");
        this.maxDuration = Objects.requireNonNull(maxDuration, "maxDuration");
    }

    /**
     * Returns the longest a ramp may last.
     *
     * @return the duration
     */
    public Duration maxDuration() {
        return maxDuration;
    }

    /**
     * Returns the wall clock's instant now: the moment a request that names no start is accepted, which is when that
     * ramp starts, however long its command waits in the queue before it runs.
     *
     * @return now
     */
    public Instant now() {
        return clock.instant();
    }

    /**
     * Tells whether a start instant is already past.
     *
     * @param startAt the client's instant
     * @return true if it is before now
     */
    public boolean past(Instant startAt) {
        return startAt.isBefore(clock.instant());
    }

    /**
     * Reads the start of a request and checks it against the window.
     *
     * @param body the request's object
     * @return the instant, or null if the request names none (it starts when accepted)
     * @throws org.gregochr.home.platform.core.problem.CommandRejectedException {@code invalid-request} if it is
     *     malformed or outside the window
     */
    public Instant startAt(JsonNode body) {
        Instant startAt = RampFields.startAt(body);
        if (startAt == null) {
            return null;
        }
        Instant now = clock.instant();
        if (startAt.isAfter(now.plus(maxLead)) || startAt.isBefore(now.minus(maxDuration))) {
            throw RampFields.invalid("startAt must be at most " + maxLead.toMinutes() + " minutes ahead and at most "
                + maxDuration.toMinutes() + " minutes behind");
        }
        return startAt;
    }
}
