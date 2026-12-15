package org.gregochr.home.sonos.command;

import org.gregochr.home.platform.core.ramp.Scale;
import org.gregochr.home.platform.core.ramp.Stepping;

/**
 * The scales of a Sonos ramp (docs/STEP-9.md 2.2). The curve arithmetic is in platform-core; what a unit is on this
 * device is here.
 */
public final class SonosScales {

    /**
     * Volume, 0 to 100, one unit per level. {@code linear} steps two levels at equal gaps, as liminal's sleep fade
     * does, and {@code wake} counts single levels. A speaker has no transition, so it steps at each level crossing,
     * and the 500 ms floor applies to the gap between points, a short gap pushing the points after it.
     */
    public static final Scale VOLUME = new Scale(1.0, 0.0, 100.0, 2.0, 1.0, Stepping.STEPPED, 0);

    private SonosScales() {
    }
}
