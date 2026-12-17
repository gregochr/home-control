package org.gregochr.home.hue.command;

import java.time.Instant;
import java.util.Objects;

import org.gregochr.home.platform.core.ramp.Curve;

/**
 * A checked {@code ramp} body (STEP-9 2.1).
 *
 * @param rampKey the client's idempotency key, scoped to the room or zone
 * @param curve the curve
 * @param from the starting brightness in percent, or null for the group's current brightness when the ramp starts
 * @param to the end brightness in percent; 0 ends with the lights off
 * @param mirekFrom the starting colour temperature, or null for the group's reported one (only with {@code mirekTo})
 * @param mirekTo the end colour temperature, or null for none
 * @param durationMs the length of the ramp
 * @param startAt when it starts, or null for when it is accepted
 * @param thenOff true to turn the lights off at the end
 * @param acceptedAt when the request was accepted, which is when a ramp with no {@code startAt} starts; null for a
 *     request made without a clock (the ramp then starts when its command runs). It is a wall instant like
 *     {@code startAt}, turned into a ticker reading once: a step of the system clock while the request is queued
 *     moves the start by the step, as it does for a {@code startAt}
 */
public record RampRequest(String rampKey, Curve curve, Double from, double to, Integer mirekFrom, Integer mirekTo,
        long durationMs, Instant startAt, boolean thenOff, Instant acceptedAt) {

    /** A request that records no acceptance time. */
    public RampRequest(String rampKey, Curve curve, Double from, double to, Integer mirekFrom, Integer mirekTo,
            long durationMs, Instant startAt, boolean thenOff) {
        this(rampKey, curve, from, to, mirekFrom, mirekTo, durationMs, startAt, thenOff, null);
    }

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if the key or the curve is null
     */
    public RampRequest {
        Objects.requireNonNull(rampKey, "rampKey");
        Objects.requireNonNull(curve, "curve");
    }

    /**
     * Returns when the ramp starts, if that is known before it runs.
     *
     * @return the client's {@code startAt}, else the time of acceptance, else null
     */
    public Instant requestedStart() {
        return startAt != null ? startAt : acceptedAt;
    }

    /**
     * Returns the normalised body without its key: equal bodies give equal fingerprints, so a re-post of one key is
     * told apart from a changed ramp.
     *
     * @return the fingerprint
     */
    public String fingerprint() {
        return curve.wire() + '|' + from + '|' + to + '|' + mirekFrom + '|' + mirekTo + '|' + durationMs + '|'
            + startAt + '|' + thenOff;
    }
}
