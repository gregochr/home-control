package org.gregochr.home.platform.core.state;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * The ramp running, or waiting to run, on a resource: the {@code ramp} member of its state (STEP-9 2.7, ADR-0033).
 * It is {@code null} in {@link ResourceState#ramp()} when the resource has none.
 *
 * <p>{@code from} and {@code mirekFrom} are always the <em>resolved</em> values, never "the current one". After a
 * rebase, {@code from}, {@code startAt} and {@code durationMs} describe the rebased curve, so posting the member as it
 * stands resumes the ramp exactly. The member never carries a device value other than the ramp's own start and end.
 *
 * @param commandId the ramp command's ID
 * @param rampKey the client's idempotency key, 1 to 64 characters
 * @param curve the curve's wire name: {@code cubic}, {@code linear}, {@code logarithmic} or {@code wake}
 * @param from the resolved start value; its scale is kept (a Hue percentage has two decimals, a Sonos volume none)
 * @param to the end value, in the same unit
 * @param mirekFrom the resolved start colour temperature, or null when the ramp has none (always null on Sonos)
 * @param mirekTo the end colour temperature, or null; set exactly when {@code mirekFrom} is
 * @param durationMs the length of the curve, in milliseconds
 * @param startAt when the curve starts
 * @param endAt when the curve ends
 * @param thenOff whether the device is switched off (Hue) or paused (Sonos) at the end
 * @param state where the ramp is in its life
 * @param failures how many points in a row have failed; a point that lands resets it to 0
 * @param lastProblem the last failed point's problem, or null
 */
public record RampState(String commandId, String rampKey, String curve, BigDecimal from, BigDecimal to,
        Integer mirekFrom, Integer mirekTo, long durationMs, Instant startAt, Instant endAt, boolean thenOff,
        Phase state, int failures, LastProblem lastProblem) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a member that is never null is null
     * @throws IllegalArgumentException if {@code durationMs} or {@code failures} is negative, or only one of the two
     *     mirek members is set
     */
    public RampState {
        Objects.requireNonNull(commandId, "commandId");
        Objects.requireNonNull(rampKey, "rampKey");
        Objects.requireNonNull(curve, "curve");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(startAt, "startAt");
        Objects.requireNonNull(endAt, "endAt");
        Objects.requireNonNull(state, "state");
        if (durationMs < 0) {
            throw new IllegalArgumentException("durationMs must not be negative");
        }
        if (failures < 0) {
            throw new IllegalArgumentException("failures must not be negative");
        }
        if ((mirekFrom == null) != (mirekTo == null)) {
            throw new IllegalArgumentException("mirekFrom and mirekTo are set together or not at all");
        }
    }

    /** Where a ramp is in its life. */
    public enum Phase {
        /** Before {@code startAt}. */
        SCHEDULED("scheduled"),
        /** Between {@code startAt} and the end point. */
        RUNNING("running"),
        /** The end point has been taken and the ramp is landing. */
        ENDING("ending");

        private final String wire;

        Phase(String wire) {
            this.wire = wire;
        }

        /**
         * Returns the name used on the wire.
         *
         * @return {@code scheduled}, {@code running} or {@code ending}
         */
        public String wire() {
            return wire;
        }
    }

    /**
     * Why the last point failed: the problem's type and the step, never its detail or a device value.
     *
     * @param type the problem's {@code type} URI, such as {@code urn:home-control:problem:device-timeout}
     * @param failedStep the step that failed, such as {@code ramp/end}, or null where the problem names none
     */
    public record LastProblem(String type, String failedStep) {

        /**
         * Checks the type.
         *
         * @throws NullPointerException if the type is null
         */
        public LastProblem {
            Objects.requireNonNull(type, "type");
        }
    }
}
