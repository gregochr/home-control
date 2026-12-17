package org.gregochr.home.sonos.command;

import java.time.Instant;
import java.util.Objects;

import org.gregochr.home.platform.core.ramp.Curve;

/**
 * A checked ramp request (docs/STEP-9.md 2.1).
 *
 * @param rampKey the client's idempotency key
 * @param curve the curve
 * @param from the volume to start from, or null to start from the room's volume when the ramp starts
 * @param to the volume to end on
 * @param durationMs how long the ramp lasts, in milliseconds
 * @param startAt when the ramp starts, or null to start when it is accepted
 * @param thenOff true to pause the room when the ramp ends
 * @param acceptedAt when the request was accepted, which is when a ramp with no {@code startAt} starts; null for a
 *     request made without a clock (the ramp then starts when its command runs). It is a wall instant like
 *     {@code startAt}, turned into a ticker reading once, so a ramp that waits in the queue is still placed along
 *     its curve as of acceptance
 */
public record RampRequest(String rampKey, Curve curve, Integer from, int to, long durationMs, Instant startAt,
                          boolean thenOff, Instant acceptedAt) {

    /** A request that records no acceptance time. */
    public RampRequest(String rampKey, Curve curve, Integer from, int to, long durationMs, Instant startAt,
                       boolean thenOff) {
        this(rampKey, curve, from, to, durationMs, startAt, thenOff, null);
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
     * The normalised text a re-post of the key is compared by: every field that changes what the ramp does, so the
     * same request in another field order, or with fields this service ignores, is the same ramp.
     *
     * @return the text
     */
    public String fingerprint() {
        return String.join("|", curve.wire(), String.valueOf(from), String.valueOf(to), String.valueOf(durationMs),
            String.valueOf(startAt), String.valueOf(thenOff));
    }
}
