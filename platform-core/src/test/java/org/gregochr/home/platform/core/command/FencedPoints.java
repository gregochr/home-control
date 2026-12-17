package org.gregochr.home.platform.core.command;

/**
 * Fences a ramp point as the cancel of its ramp does, for tests in other modules (it ships in the test-fixtures jar).
 */
public final class FencedPoints {

    private FencedPoints() {
    }

    /**
     * Fences a point.
     *
     * @param point the point
     * @return the same point, now fenced
     */
    public static RampPoint fence(RampPoint point) {
        point.fence();
        return point;
    }
}
