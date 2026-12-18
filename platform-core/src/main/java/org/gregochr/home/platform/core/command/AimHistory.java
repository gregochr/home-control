package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.List;

/**
 * The aims of a ramp's calls, kept for a watch of a device whose long transitions are reported part-way through (Hue:
 * a glide of a minute is reported at its target at once and then at values from along it, which can lag by most of
 * the glide). An immutable copy, published in the ramp's view.
 *
 * @param landed the aims that landed, oldest first, as far back as the reach goes and the one before that, at most
 *     {@link #MAX_LANDED}
 * @param doubts the aims of calls that may have reached the device and have not landed
 */
public record AimHistory(List<Landed> landed, List<Double> doubts) {

    /** The least a report may lag, whatever the transition: it covers merged events and a slow report. */
    public static final Duration MIN_REACH = Duration.ofSeconds(3);

    /**
     * The most landed aims kept. A reach is about one glide and the calls of a glide are about one glide apart, so a
     * reach holds a few aims; the cap only bounds a ramp that follows short steps with one long glide.
     */
    public static final int MAX_LANDED = 64;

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
     * @param transitionNanos how long the call's transition lasts, as far as it was known when the call landed
     */
    public record Landed(double units, long landsAtTick, long transitionNanos) {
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
     * Returns how long after its transition ends an aim may still be reported, at a report: a report may lag by up to
     * one glide, so the latest call's transition, and by at least {@link #MIN_REACH}.
     *
     * @return the reach in nanoseconds
     */
    public long reachNanos() {
        return Math.max(MIN_REACH_NANOS, landed.isEmpty() ? 0L : landed.get(landed.size() - 1).transitionNanos());
    }

    /**
     * Returns the levels a report may show at a tick: the aims whose transition ends no more than the
     * {@linkplain #reachNanos() reach} before the tick, or later; the one landed just before them (where the oldest of
     * those transitions began), or the level before the ramp if none landed before them; and every aim in doubt. With
     * no call landed, it is the level before the ramp and the aims in doubt.
     *
     * @param beforeUnits the level before the ramp
     * @param nowTick the ticker's reading
     * @return the span, from the lowest to the highest level
     */
    public Span reach(double beforeUnits, long nowTick) {
        long cutoff = nowTick - reachNanos();
        int first = 0;
        while (first < landed.size() && landed.get(first).landsAtTick() - cutoff < 0) {
            first++;
        }
        double low = Double.POSITIVE_INFINITY;
        double high = Double.NEGATIVE_INFINITY;
        if (first == 0) {
            low = beforeUnits;
            high = beforeUnits;
        }
        for (int i = Math.max(0, first - 1); i < landed.size(); i++) {
            low = Math.min(low, landed.get(i).units());
            high = Math.max(high, landed.get(i).units());
        }
        for (double doubt : doubts) {
            low = Math.min(low, doubt);
            high = Math.max(high, doubt);
        }
        return new Span(low, high);
    }
}
