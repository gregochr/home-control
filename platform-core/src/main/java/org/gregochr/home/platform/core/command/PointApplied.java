package org.gregochr.home.platform.core.command;

import java.util.Optional;

/**
 * What a point's executor returns, as the {@code applied} value of its {@code Succeeded}, when the call reached the
 * device. A {@code Succeeded} without it is a point that was skipped (fenced, or given no slot), and the ramp
 * ignores it; an {@code END} point that is skipped or fails is tried again, at least 250 ms later, until the end
 * lands or 60 s have passed (STEP-9 2.8). The {@code END} of a ramp that goes nowhere (a noop ramp) makes no device
 * call unless the ramp turns the device off at the end, and then succeeds with this value only if it did. A retried
 * {@code END} of a ramp already past its commit point (a failed pause) goes straight to the pause (step 9b3).
 *
 * @param units the level the call aimed at, in the ramp's units
 * @param mirek the colour temperature the call aimed at, or null
 * @param carriedOn true if the call carried the "turn on" that the ramp was still waiting to land
 * @param landsAtTick when the device finishes the call's own transition, on the ticker; a stepping device has
 *     already finished, so it is the tick the call was made
 * @param transitionNanos how long the call's own transition lasts, as the call asked for it: 0 for a stepping device.
 *     A watch that judges a long transition's in-flight reports reaches back by it.
 */
public record PointApplied(double units, Integer mirek, boolean carriedOn, long landsAtTick, long transitionNanos) {

    /**
     * Checks the transition.
     *
     * @throws IllegalArgumentException if the transition is negative
     */
    public PointApplied {
        if (transitionNanos < 0) {
            throw new IllegalArgumentException("a transition cannot be negative");
        }
    }

    /**
     * Creates the value of a call with no transition of its own (a stepping device).
     *
     * @param units the level the call aimed at, in the ramp's units
     * @param mirek the colour temperature the call aimed at, or null
     * @param carriedOn true if the call carried the "turn on"
     * @param landsAtTick the tick the call was made
     */
    public PointApplied(double units, Integer mirek, boolean carriedOn, long landsAtTick) {
        this(units, mirek, carriedOn, landsAtTick, 0L);
    }

    /**
     * Returns what a point's result applied, if it reached the device.
     *
     * @param result the point's result
     * @return the applied value of a {@code Succeeded}, or empty for a skipped point or any other result
     */
    static Optional<PointApplied> of(Outcome.Executed result) {
        return result instanceof Outcome.Succeeded succeeded && succeeded.applied() instanceof PointApplied applied
            ? Optional.of(applied) : Optional.empty();
    }
}
