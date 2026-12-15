package org.gregochr.home.platform.core.ramp;

/**
 * One point of a ramp: at an offset from the ramp's start the value is, or from then on aims at, a number of units.
 *
 * @param offsetMs the offset from the ramp's start, 0 or more
 * @param units the level, in the ramp's scale units
 * @param mirek the colour temperature at this point, or null when the ramp has none
 */
public record Point(long offsetMs, double units, Integer mirek) {

    /**
     * Checks the offset.
     *
     * @throws IllegalArgumentException if the offset is negative
     */
    public Point {
        if (offsetMs < 0) {
            throw new IllegalArgumentException("a point's offset is not negative: " + offsetMs);
        }
    }
}
