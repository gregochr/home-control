package org.gregochr.home.platform.core.ramp;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * What a unit is on one device, and the device-specific constants of a ramp (docs/STEP-9.md 2.2). The curves place
 * points where the value crosses each whole unit, so a unit is the device's quantum: one step of the bridge's 1 to 254
 * brightness scale, or one volume level. Each service supplies its own scale; this type holds no device.
 *
 * @param unitsPerValue the units in one device value: 2.54 for Hue (a percentage), 1 for Sonos
 * @param lowestUnit the lowest unit, which is also "off" or silent
 * @param highestUnit the highest unit
 * @param linearStep the step of {@link Curve#LINEAR}, in units. A step above one unit gives equal time gaps between
 *     levels that far apart (Sonos, 2); a step of one unit places points where the value crosses each whole unit
 *     like every other curve (Hue)
 * @param wakeStep the unit {@link Curve#WAKE} counts its range in, in units: 1 for Sonos, and 2.54 (one whole percent)
 *     for Hue, so a Hue wake ramp lands on the same levels as the volume ramp it mirrors
 * @param stepping how the device follows a schedule between points
 * @param valueDecimals the decimals of a device value sent: 2 for Hue, 0 for Sonos
 */
public record Scale(double unitsPerValue, double lowestUnit, double highestUnit, double linearStep, double wakeStep,
                    Stepping stepping, int valueDecimals) {

    private static final double SNAP = 1e-9;

    /**
     * Checks the scale.
     *
     * @throws IllegalArgumentException if a size is not positive, the range is empty or the decimals are negative
     * @throws NullPointerException if the stepping is missing
     */
    public Scale {
        Objects.requireNonNull(stepping, "stepping");
        if (unitsPerValue <= 0 || linearStep <= 0 || wakeStep <= 0 || valueDecimals < 0) {
            throw new IllegalArgumentException("a scale needs positive sizes and non-negative decimals");
        }
        if (lowestUnit >= highestUnit) {
            throw new IllegalArgumentException("a scale needs a lowest unit below its highest");
        }
    }

    /**
     * Turns a device value into units. A value within a billionth of a whole unit is snapped to it, so a start of
     * 100 % is exactly 254 units whatever the binary rounding of 2.54, and the levels strictly below it are the same
     * whole units liminal counts down through.
     *
     * @param value a device value
     * @return the units
     */
    public double toUnits(double value) {
        double raw = value * unitsPerValue;
        double nearest = Math.rint(raw);
        return Math.abs(raw - nearest) < SNAP ? nearest : raw;
    }

    /**
     * Turns units into the device value to send: rounded half up to {@link #valueDecimals()} decimals.
     *
     * @param units units, from 0 up
     * @return the device value
     */
    public double toValue(double units) {
        return BigDecimal.valueOf(units / unitsPerValue).setScale(valueDecimals, RoundingMode.HALF_UP).doubleValue();
    }

    /**
     * Tells whether the device glides between calls ({@link Stepping#GLIDING}), so a long transition goes on after
     * its call.
     *
     * @return true for a gliding device
     */
    public boolean gliding() {
        return stepping == Stepping.GLIDING;
    }

    /**
     * Tells whether a unit count is on the device's range.
     *
     * @param units a unit count
     * @return true from the lowest to the highest unit, both included
     */
    public boolean contains(double units) {
        return units >= lowestUnit - SNAP && units <= highestUnit + SNAP;
    }
}
