package org.gregochr.home.platform.core.ramp;

/**
 * Scales shaped like the two services' real ones (HueScales.BRIGHTNESS and SonosScales.VOLUME), so platform-core's own
 * tests can run the curves on a gliding and a stepping device without depending on a service.
 */
final class RampScales {

    /** Brightness as a percentage, 2.54 units each: gliding, linear at every unit, wake in whole percent. */
    static final Scale GLIDING = new Scale(2.54, 0.0, 254.0, 1.0, 2.54, Stepping.GLIDING, 2);

    /** Volume, one unit a level: stepping, linear in twos, wake in single levels. */
    static final Scale STEPPED = new Scale(1.0, 0.0, 100.0, 2.0, 1.0, Stepping.STEPPED, 0);

    private RampScales() {
    }
}
