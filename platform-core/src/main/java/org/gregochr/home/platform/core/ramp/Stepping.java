package org.gregochr.home.platform.core.ramp;

/**
 * How a device follows a schedule between two points. It decides the 500 ms floor's meaning and what the curve's value
 * is between points (docs/STEP-9.md 2.2).
 */
public enum Stepping {

    /**
     * The device glides: each call carries a transition to the next point (Hue). The curve's value between points is
     * the linear interpolation of the points, and the 500 ms floor applies to a call's transition, never to a point's
     * offset.
     */
    GLIDING,

    /**
     * The device jumps: there is no transition (Sonos). The curve's value between points is the last point crossed,
     * and the 500 ms floor applies to the gap between points, so a short gap pushes the points after it.
     */
    STEPPED
}
