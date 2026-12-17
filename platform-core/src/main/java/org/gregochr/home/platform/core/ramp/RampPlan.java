package org.gregochr.home.platform.core.ramp;

import java.util.Objects;

/**
 * A ramp as pure arithmetic: a curve on a scale, from one level to another over a duration, with an optional colour
 * temperature that moves linearly in progress whatever the curve. {@link #schedule()} turns it into points
 * (docs/STEP-9.md 2.2); nothing here reads a clock or names a device.
 *
 * @param curve the curve
 * @param scale the device's scale
 * @param fromUnits the starting level, in units
 * @param toUnits the target level, in units
 * @param mirekFrom the starting colour temperature, or null; set exactly when {@code mirekTo} is
 * @param mirekTo the target colour temperature, or null
 * @param durationMs the length of the ramp, more than zero
 */
public record RampPlan(Curve curve, Scale scale, double fromUnits, double toUnits, Integer mirekFrom,
                       Integer mirekTo, long durationMs) {

    /**
     * Checks the plan.
     *
     * @throws IllegalArgumentException if the duration is not positive, a level is off the scale, or only one of the
     *     two colour temperatures is given
     * @throws NullPointerException if the curve or the scale is missing
     */
    public RampPlan {
        Objects.requireNonNull(curve, "curve");
        Objects.requireNonNull(scale, "scale");
        if (durationMs <= 0) {
            throw new IllegalArgumentException("a ramp lasts longer than zero: " + durationMs);
        }
        if (!scale.contains(fromUnits) || !scale.contains(toUnits)) {
            throw new IllegalArgumentException("a ramp's levels are on the scale: " + fromUnits + " to " + toUnits);
        }
        if ((mirekFrom == null) != (mirekTo == null)) {
            throw new IllegalArgumentException("a ramp has both colour temperatures or neither");
        }
    }

    /**
     * Tells whether the ramp moves the level. It is the one decision every call built from a ramp asks: a ramp that
     * does not change the level (a colour-only ramp) never sends a level and never records an aim at one.
     *
     * @return true if the target level differs from the starting level
     */
    public boolean changesBrightness() {
        return Double.compare(fromUnits, toUnits) != 0;
    }

    /**
     * Makes a plan from device values: a Hue percentage, or a Sonos volume.
     *
     * @param curve the curve
     * @param scale the device's scale
     * @param from the starting device value
     * @param to the target device value
     * @param mirekFrom the starting colour temperature, or null
     * @param mirekTo the target colour temperature, or null
     * @param durationMs the length of the ramp
     * @return the plan, in units
     */
    public static RampPlan ofValues(Curve curve, Scale scale, double from, double to, Integer mirekFrom,
                                    Integer mirekTo, long durationMs) {
        return new RampPlan(curve, scale, scale.toUnits(from), scale.toUnits(to), mirekFrom, mirekTo, durationMs);
    }

    /**
     * Computes the points of this ramp.
     *
     * @return the schedule: offsets from the ramp's start, the last point on the target at {@code durationMs}
     */
    public Schedule schedule() {
        return ScheduleBuilder.build(this);
    }

    /**
     * Returns the colour temperature at a progress: linear from {@code mirekFrom} to {@code mirekTo}, rounded, as
     * liminal's dusk fade does.
     *
     * @param progress progress in [0, 1]
     * @return the colour temperature, or null when the ramp has none
     */
    public Integer mirekAt(double progress) {
        if (mirekFrom == null) {
            return null;
        }
        return (int) Math.round(mirekFrom + progress * (mirekTo - mirekFrom));
    }

    /**
     * Returns the same curve over the time that remains, from a new level (O2: a volume nudge moves the fade rather
     * than ending it). The colour temperature carries on from where it had got to. A level that reaches or passes the
     * target leaves a ramp with nothing to change, so its schedule has no points.
     *
     * @param units the new level
     * @param atOffsetMs the offset at which the ramp is rebased, before its end
     * @return the plan for the remaining time
     * @throws IllegalArgumentException if the offset is not within the ramp, or the level is off the scale
     */
    public RampPlan rebase(double units, long atOffsetMs) {
        if (atOffsetMs < 0 || atOffsetMs >= durationMs) {
            throw new IllegalArgumentException("a ramp is rebased within its length: " + atOffsetMs);
        }
        boolean passed = (units - toUnits) * Math.signum(toUnits - fromUnits) >= 0;
        return new RampPlan(curve, scale, passed ? toUnits : units, toUnits,
            mirekAt((double) atOffsetMs / durationMs), mirekTo, durationMs - atOffsetMs);
    }
}
