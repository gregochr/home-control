package org.gregochr.home.platform.core.ramp;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The points of a ramp, in time order, as {@link RampPlan#schedule()} computes them (docs/STEP-9.md 2.2). It is a pure
 * value: the offsets are from the ramp's own start (an absolute schedule), and nothing here reads a clock or knows a
 * device. The last point lands exactly on the target at {@code durationMs}; a ramp that changes nothing has no points.
 *
 * <p>A schedule made by {@link #from(long)} keeps the original offsets and drops the points already passed, so a
 * resumed ramp is the same absolute schedule, joined part-way through.
 *
 * @param points the points, offsets not decreasing
 * @param originMs the offset the schedule is read from: 0, or the offset it was resumed at
 * @param startUnits the value at {@code originMs}
 * @param endUnits the value at {@code durationMs}
 * @param durationMs the ramp's whole duration, from its own start
 * @param stepping how the device follows the points
 */
public record Schedule(List<Point> points, long originMs, double startUnits, double endUnits, long durationMs,
                       Stepping stepping) {

    /** The least a call's transition lasts, and, on a stepping device, the least gap between points. */
    public static final long TRANSITION_FLOOR_MS = 500;

    /**
     * Checks the schedule and makes its points immutable.
     *
     * @throws IllegalArgumentException if the duration is not positive or the origin is outside the ramp
     * @throws NullPointerException if the points or the stepping are missing
     */
    public Schedule {
        points = List.copyOf(points);
        Objects.requireNonNull(stepping, "stepping");
        if (durationMs <= 0) {
            throw new IllegalArgumentException("a schedule lasts longer than zero: " + durationMs);
        }
        if (originMs < 0 || originMs > durationMs) {
            throw new IllegalArgumentException("the origin is within the ramp: " + originMs);
        }
    }

    /**
     * Returns the curve's value at an offset. A gliding device (Hue) has the points linearly interpolated, so a call
     * aims at a point on the curve, and a wake ramp glides between its levels. A stepping device (Sonos) has the last
     * point crossed.
     *
     * @param offsetMs the offset from the ramp's start
     * @return the value, in units: the start value before the first point and the end value from the end
     */
    public double unitsAt(long offsetMs) {
        if (offsetMs >= durationMs) {
            return endUnits;
        }
        int after = firstAfter(offsetMs);
        if (stepping == Stepping.STEPPED) {
            return after == 0 ? startUnits : points.get(after - 1).units();
        }
        long fromMs = after == 0 ? originMs : points.get(after - 1).offsetMs();
        double fromUnits = after == 0 ? startUnits : points.get(after - 1).units();
        if (offsetMs <= fromMs) {
            return fromUnits;
        }
        long toMs = after == points.size() ? durationMs : points.get(after).offsetMs();
        double toUnits = after == points.size() ? endUnits : points.get(after).units();
        return fromUnits + (toUnits - fromUnits) * (offsetMs - fromMs) / (toMs - fromMs);
    }

    /**
     * Resumes the schedule at an offset: the points after it, still at their original offsets, and the value there
     * as the new start (O10). An offset at or past the end leaves no points and starts at the end value, so a ramp
     * that should already be over applies its end state at once.
     *
     * @param offsetMs the offset to resume at; one before this schedule's origin is taken as the origin
     * @return the rest of the schedule
     */
    public Schedule from(long offsetMs) {
        long at = Math.min(Math.max(offsetMs, originMs), durationMs);
        List<Point> rest = new ArrayList<>(points.subList(firstAfter(at), points.size()));
        return new Schedule(rest, at, unitsAt(at), endUnits, durationMs, stepping);
    }

    /**
     * Returns how long the call for a point lasts: the gap to the next point, or to the end for the last one, and at
     * least {@link #TRANSITION_FLOOR_MS} (the Hue floor, which never moves a point's offset).
     *
     * @param index the point's index
     * @return the transition, in milliseconds
     * @throws IndexOutOfBoundsException if there is no such point
     */
    public long transitionAfterMs(int index) {
        long next = index + 1 < points.size() ? points.get(index + 1).offsetMs() : durationMs;
        return Math.max(TRANSITION_FLOOR_MS, next - points.get(index).offsetMs());
    }

    /** Returns the index of the first point after an offset, or the number of points when there is none. */
    private int firstAfter(long offsetMs) {
        int index = 0;
        while (index < points.size() && points.get(index).offsetMs() <= offsetMs) {
            index++;
        }
        return index;
    }
}
