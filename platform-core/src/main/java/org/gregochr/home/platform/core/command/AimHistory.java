package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.List;

/**
 * The aims of a ramp's calls, kept for a watch of a device whose long transitions are reported part-way through (Hue:
 * a glide of a minute is reported at its target at once and then at values from along it, which can lag by most of
 * the glide). Each aim stays reportable for its own transition (at least {@link #MIN_REACH}) after it lands, a time
 * fixed when it lands, so an aim that has stopped being reportable never becomes reportable again. An immutable copy,
 * published in the ramp's view.
 *
 * @param landed the aims that landed, oldest first, from the one before the oldest reportable aim on
 * @param doubts the aims of calls that may have reached the device and have not landed
 * @param pruned true once an older aim has been dropped: the level before the ramp is then no longer the aim before
 *     the first one kept
 */
public record AimHistory(List<Landed> landed, List<Double> doubts, boolean pruned) {

    /** The least a report may lag, whatever the transition: it covers merged events and a slow report. */
    public static final Duration MIN_REACH = Duration.ofSeconds(3);

    private static final long MIN_REACH_NANOS = MIN_REACH.toNanos();

    /** Copies the lists. */
    public AimHistory {
        landed = List.copyOf(landed);
        doubts = List.copyOf(doubts);
    }

    /**
     * A call's aim that landed.
     *
     * @param units the level the call aimed at, in the ramp's units
     * @param landsAtTick when the device finishes the call's transition, on the ticker
     * @param transitionNanos how long the call's transition lasts, as the call asked for it
     */
    public record Landed(double units, long landsAtTick, long transitionNanos) {

        /**
         * Tells whether a report at a tick may still show this aim: no more than its own transition (at least
         * {@link #MIN_REACH}) after its glide ended. The same at every later tick or never, so it only ever turns
         * false.
         *
         * @param nowTick the ticker's reading
         * @return true if the aim is reportable
         */
        public boolean reportableAt(long nowTick) {
            return nowTick - landsAtTick <= Math.max(transitionNanos, MIN_REACH_NANOS);
        }
    }

    /**
     * The lowest and highest level a report may show without the ramp having been changed from outside.
     *
     * @param low the lowest, in units
     * @param high the highest, in units
     */
    public record Span(double low, double high) {
    }

    /**
     * Finds the oldest aim a report at a tick may still show.
     *
     * @param landed the aims, oldest first
     * @param nowTick the ticker's reading
     * @return its index, or the size if none is reportable
     */
    static int oldestReportable(List<Landed> landed, long nowTick) {
        int first = 0;
        while (first < landed.size() && !landed.get(first).reportableAt(nowTick)) {
            first++;
        }
        return first;
    }

    /**
     * Returns the levels a report may show at a tick: every aim that is still reportable and the aim before each (where
     * its glide began: a reportable aim's predecessor may itself be reportable no longer), the last aim landed (where
     * the device rests, however long ago), the level before the ramp if no aim has landed, or the first aim the
     * ramp ever made is reportable and nothing has been dropped, and every aim in doubt.
     *
     * @param beforeUnits the level before the ramp
     * @param nowTick the ticker's reading
     * @return the span, from the lowest to the highest level
     */
    public Span reach(double beforeUnits, long nowTick) {
        return reach(beforeUnits, beforeUnits, nowTick);
    }

    /**
     * As {@link #reach(double, long)}, for rooms that had different levels before the ramp: the span from the lowest
     * to the highest of them counts wherever the single level did (until the first aim is no longer reportable, or
     * an aim has been dropped).
     *
     * @param beforeLow the lowest level any tracked room had before the ramp
     * @param beforeHigh the highest level any tracked room had before the ramp
     * @param nowTick the ticker's reading
     * @return the span, from the lowest to the highest level
     */
    public Span reach(double beforeLow, double beforeHigh, long nowTick) {
        double[] span = {Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY};
        int last = landed.size() - 1;
        if (landed.isEmpty()) {
            widen(span, beforeLow);
            widen(span, beforeHigh);
        }
        for (int i = 0; i <= last; i++) {
            Landed aim = landed.get(i);
            boolean reportable = aim.reportableAt(nowTick);
            if (reportable || i == last) {
                widen(span, aim.units());
            }
            if (reportable && i > 0) {
                widen(span, landed.get(i - 1).units());
            } else if (reportable && !pruned) {
                widen(span, beforeLow);
                widen(span, beforeHigh);
            }
        }
        for (double doubt : doubts) {
            widen(span, doubt);
        }
        return new Span(span[0], span[1]);
    }

    private static void widen(double[] span, double units) {
        span[0] = Math.min(span[0], units);
        span[1] = Math.max(span[1], units);
    }
}
