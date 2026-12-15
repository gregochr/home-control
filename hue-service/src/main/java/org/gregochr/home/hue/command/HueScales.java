package org.gregochr.home.hue.command;

import org.gregochr.home.platform.core.ramp.Scale;
import org.gregochr.home.platform.core.ramp.Stepping;

/**
 * The scales of a Hue ramp (docs/STEP-9.md 2.2). The curve arithmetic is in platform-core; what a unit is on this
 * device is here.
 */
public final class HueScales {

    /** Units in one percent: the bridge's 1 to 254 brightness scale over 100 %. */
    private static final double UNITS_PER_PERCENT = 2.54;

    /** Highest brightness unit, 100 %. */
    private static final double HIGHEST_UNIT = 254.0;

    /**
     * Brightness as a decimal percentage. A unit is one step of the bridge's scale (about 0.39 %), and a unit
     * {@code u} is sent as {@code round(u / 2.54)} to two decimals, half up. {@code linear} places a point at each
     * whole unit, and {@code wake} counts its range in whole percent, so a Hue wake ramp lands on the same levels as
     * the volume ramp it mirrors. The device glides between points, so the 500 ms floor applies to a call's
     * transition and never moves a point.
     */
    public static final Scale BRIGHTNESS = new Scale(UNITS_PER_PERCENT, 0.0, HIGHEST_UNIT, 1.0, UNITS_PER_PERCENT,
        Stepping.GLIDING, 2);

    private HueScales() {
    }
}
