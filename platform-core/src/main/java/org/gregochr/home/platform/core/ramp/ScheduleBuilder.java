package org.gregochr.home.platform.core.ramp;

import java.util.ArrayList;
import java.util.List;

/**
 * Places the points of a {@link RampPlan} (docs/STEP-9.md 2.2, docs/PLAN.md step 9). Pure arithmetic on the plan.
 *
 * <p>Four ways of placing points, by what the plan asks for:
 * <ul>
 *   <li>a ramp that changes nothing in brightness: no points, or one at each whole colour temperature;</li>
 *   <li>{@code wake}: a stepped formula at equal gaps;</li>
 *   <li>{@code linear} on a scale whose step is above one unit: equal gaps between levels that step apart;</li>
 *   <li>everything else: a point where the value crosses each whole unit, found by inverting the curve.</li>
 * </ul>
 */
final class ScheduleBuilder {

    private static final double SAME = 1e-9;
    private static final long MINUTE_MS = 60_000L;

    private ScheduleBuilder() {
    }

    static Schedule build(RampPlan plan) {
        List<Point> points;
        if (same(plan.fromUnits(), plan.toUnits())) {
            points = colourOnly(plan);
        } else if (plan.curve() == Curve.WAKE) {
            points = wake(plan);
        } else if (plan.curve() == Curve.LINEAR && plan.scale().linearStep() > 1.0) {
            points = equalGaps(plan);
        } else {
            points = crossings(plan);
        }
        if (plan.scale().stepping() == Stepping.STEPPED) {
            points = floorGaps(points, plan.durationMs());
        }
        return new Schedule(points, 0, plan.fromUnits(), plan.toUnits(), plan.durationMs(),
            plan.scale().stepping());
    }

    private static boolean same(double a, double b) {
        return Math.abs(a - b) < SAME;
    }

    /** One point at each whole colour temperature strictly between the two, then the target; none if they match. */
    private static List<Point> colourOnly(RampPlan plan) {
        List<Point> points = new ArrayList<>();
        if (plan.mirekFrom() == null || plan.mirekFrom().equals(plan.mirekTo())) {
            return points;
        }
        int from = plan.mirekFrom();
        int to = plan.mirekTo();
        int direction = Integer.signum(to - from);
        for (int mirek = from + direction; mirek != to; mirek += direction) {
            double progress = (double) (mirek - from) / (to - from);
            points.add(new Point(offsetOf(progress, plan.durationMs()), plan.toUnits(), mirek));
        }
        points.add(new Point(plan.durationMs(), plan.toUnits(), to));
        return points;
    }

    /**
     * The points of {@code wake}: {@code steps = max(1, min(range, minutes))} at gaps of {@code durationMs / steps},
     * the value at step {@code i} being {@code from + (range * i + steps / 2) / steps} in whole wake units, integer
     * division, so the last lands on the target.
     */
    private static List<Point> wake(RampPlan plan) {
        double wakeStep = plan.scale().wakeStep();
        long range = Math.max(1L, Math.round(Math.abs(plan.toUnits() - plan.fromUnits()) / wakeStep));
        long steps = Math.max(1L, Math.min(range, plan.durationMs() / MINUTE_MS));
        double direction = Math.signum(plan.toUnits() - plan.fromUnits());
        double start = plan.fromUnits() / wakeStep;
        List<Point> points = new ArrayList<>();
        for (long step = 1; step <= steps; step++) {
            long offset = (step * plan.durationMs() + steps / 2) / steps;
            double units = step == steps ? plan.toUnits()
                : (start + direction * ((range * step + steps / 2) / steps)) * wakeStep;
            points.add(new Point(offset, units, plan.mirekAt((double) step / steps)));
        }
        return points;
    }

    /**
     * The points of {@code linear} on a coarse scale: levels {@code linearStep} apart from the start, then the
     * target, at equal gaps of {@code durationMs / number of levels}, each offset rounded.
     */
    private static List<Point> equalGaps(RampPlan plan) {
        double direction = Math.signum(plan.toUnits() - plan.fromUnits());
        List<Double> levels = new ArrayList<>();
        for (long k = 1;; k++) {
            double units = plan.fromUnits() + direction * plan.scale().linearStep() * k;
            if ((plan.toUnits() - units) * direction <= SAME) {
                break;
            }
            levels.add(units);
        }
        levels.add(plan.toUnits());
        long count = levels.size();
        List<Point> points = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            long step = i + 1L;
            long offset = (step * plan.durationMs() + count / 2) / count;
            points.add(new Point(offset, levels.get(i), plan.mirekAt((double) step / count)));
        }
        return points;
    }

    /**
     * The points of a curve placed by its shape. With {@code lo} and {@code hi} the lower and higher level, each
     * whole unit {@code u} strictly between them has the falling progress {@code q = f^-1((u - lo) / (hi - lo))}. A
     * falling ramp reaches {@code u} at {@code q}, and a rising one, the same ramp played backwards, at {@code 1 - q}.
     * A unit with {@code q >= 1} is past the end of the shape ({@code logarithmic} never reaches zero) and is not
     * scheduled: a falling ramp jumps to its target at {@code durationMs}, and a rising one jumps at 0 to the highest
     * such unit, the first level its curve reaches.
     */
    private static List<Point> crossings(RampPlan plan) {
        boolean falling = plan.fromUnits() > plan.toUnits();
        double lo = Math.min(plan.fromUnits(), plan.toUnits());
        double hi = Math.max(plan.fromUnits(), plan.toUnits());
        long first = (long) Math.floor(lo) + 1;
        long last = (long) Math.ceil(hi) - 1;
        List<Point> points = new ArrayList<>();
        Double jump = null;
        for (long step = 0; step <= last - first; step++) {
            double units = falling ? last - step : first + step;
            double progress = plan.curve().inverse((units - lo) / (hi - lo));
            if (progress >= 1.0) {
                jump = jump == null ? units : Math.max(jump, units);
            } else {
                double at = falling ? progress : 1.0 - progress;
                points.add(new Point(offsetOf(at, plan.durationMs()), units, plan.mirekAt(at)));
            }
        }
        if (jump != null && !falling) {
            points.addFirst(new Point(0, jump, plan.mirekAt(0.0)));
        }
        points.add(new Point(plan.durationMs(), plan.toUnits(), plan.mirekTo()));
        return points;
    }

    private static long offsetOf(double progress, long durationMs) {
        return Math.round(progress * durationMs);
    }

    /**
     * Applies the stepping device's floor to the gaps: no gap under {@link Schedule#TRANSITION_FLOOR_MS}, a short one
     * pushing the points after it by the shortfall, as liminal's {@code max(500, gap)} does. A first point at offset 0
     * (a rising ramp's jump past the unreachable levels) stays at 0, since the floor is a gap between calls and
     * nothing precedes it. A point that the push
     * would leave less than a floor before the end is dropped with every later one, since nothing is scheduled after
     * the end and the target lands exactly on it.
     */
    private static List<Point> floorGaps(List<Point> points, long durationMs) {
        if (points.isEmpty()) {
            return points;
        }
        List<Point> placed = new ArrayList<>();
        long previousRaw = 0;
        long previousPlaced = 0;
        for (Point point : points.subList(0, points.size() - 1)) {
            boolean immediate = placed.isEmpty() && point.offsetMs() == 0;
            long offset = immediate ? 0
                : previousPlaced + Math.max(Schedule.TRANSITION_FLOOR_MS, point.offsetMs() - previousRaw);
            if (offset > durationMs - Schedule.TRANSITION_FLOOR_MS) {
                break;
            }
            placed.add(new Point(offset, point.units(), point.mirek()));
            previousRaw = point.offsetMs();
            previousPlaced = offset;
        }
        placed.add(points.getLast());
        return placed;
    }
}
