package org.gregochr.home.platform.core.state;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The ramp running, or waiting to run, on a resource: the {@code ramp} member of its state (STEP-9 2.7, ADR-0033).
 * It is {@code null} in {@link ResourceState#ramp()} when the resource has none.
 *
 * <p>{@code from} and {@code mirekFrom} are always the <em>resolved</em> values, never "the current one". After a
 * rebase, {@code from}, {@code startAt} and {@code durationMs} describe the rebased curve, so posting the member as it
 * stands resumes the ramp exactly. The member never carries a device value other than the ramp's own start and end.
 *
 * @param commandId the ramp command's ID
 * @param rampKey the client's idempotency key: 1 to 64 letters, digits, dots, underscores and hyphens
 * @param curve the curve's wire name: {@code cubic}, {@code linear}, {@code logarithmic} or {@code wake}
 * @param from the resolved start value, 0 to 100; its scale is kept, except that a negative scale (as in
 *     {@code 6E+1}) becomes 0, so the value is never written in exponent form. Each service uses one scale for
 *     every value it produces (a Hue percentage has two decimals, a Sonos volume none), because 60.0 and 60.00 are
 *     unequal and a change of scale alone would emit a state event
 * @param to the end value, in the same unit, 0 to 100, with the same scale rule
 * @param mirekFrom the resolved start colour temperature, 153 to 500, or null when the ramp has none (always null
 *     on Sonos)
 * @param mirekTo the end colour temperature, 153 to 500, or null; set exactly when {@code mirekFrom} is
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
     * The curves' wire names. The state layer cannot see the {@code ramp} layer's {@code Curve}, so the names are
     * listed here, and a test asserts they equal {@code Curve}'s own wire names.
     */
    public static final Set<String> CURVES = Set.of("cubic", "linear", "logarithmic", "wake");

    private static final Pattern RAMP_KEY = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final BigDecimal MAX_LEVEL = BigDecimal.valueOf(100);
    private static final int MIN_MIREK = 153;
    private static final int MAX_MIREK = 500;

    /**
     * Checks and normalises the parts.
     *
     * @throws NullPointerException if a member that is never null is null
     * @throws IllegalArgumentException if {@code curve} is not a wire name, {@code rampKey} does not match
     *     {@code [A-Za-z0-9._-]{1,64}}, {@code from} or {@code to} is outside 0 to 100, a mirek is outside 153 to
     *     500, {@code durationMs} or {@code failures} is negative, or only one of the two mirek members is set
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
        if (!RAMP_KEY.matcher(rampKey).matches()) {
            throw new IllegalArgumentException("rampKey must match [A-Za-z0-9._-]{1,64}");
        }
        if (!CURVES.contains(curve)) {
            throw new IllegalArgumentException("curve must be cubic, linear, logarithmic or wake");
        }
        from = plain(from, "from");
        to = plain(to, "to");
        if (durationMs < 0) {
            throw new IllegalArgumentException("durationMs must not be negative");
        }
        if (failures < 0) {
            throw new IllegalArgumentException("failures must not be negative");
        }
        if ((mirekFrom == null) != (mirekTo == null)) {
            throw new IllegalArgumentException("mirekFrom and mirekTo are set together or not at all");
        }
        checkMirek(mirekFrom, "mirekFrom");
        checkMirek(mirekTo, "mirekTo");
    }

    /** Gives a level a scale of at least 0, so it never writes as {@code 6E+1}, and checks it is 0 to 100. */
    private static BigDecimal plain(BigDecimal level, String name) {
        if (level.signum() < 0 || level.compareTo(MAX_LEVEL) > 0) {
            throw new IllegalArgumentException(name + " must be from 0 to 100");
        }
        return level.scale() < 0 ? level.setScale(0) : level;
    }

    private static void checkMirek(Integer mirek, String name) {
        if (mirek != null && (mirek < MIN_MIREK || mirek > MAX_MIREK)) {
            throw new IllegalArgumentException(name + " must be from " + MIN_MIREK + " to " + MAX_MIREK);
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
