package org.gregochr.home.platform.core.command;

import java.util.List;

/**
 * The band a two-aim watch (Sonos) judges a report by: the last two aims that landed, and the span of levels the
 * ramp's rooms had before it ({@link RampStart#beforeHigh}), which stays in the band only while the first aim is
 * still reportable (the rule {@link AimHistory.Landed#reportableAt} gives each aim: at least
 * {@link AimHistory#MIN_REACH}, so a lagging report of an old level is tolerated just after the start write) and
 * until a second aim has landed. A span of one level is the single level before the ramp.
 */
public final class WatchBand {

    private WatchBand() {
    }

    /**
     * The low end of the band.
     *
     * @param watching what the watch has seen of the ramp
     * @param nowTick the ticker's reading
     * @return the level, in units
     */
    public static double low(RampView.Watching watching, long nowTick) {
        double low = Double.POSITIVE_INFINITY;
        if (watching.aimPrev() != null) {
            low = Math.min(low, watching.aimPrev());
        }
        if (watching.aimLast() != null) {
            low = Math.min(low, watching.aimLast());
        }
        return spanCounts(watching.history(), nowTick) ? Math.min(low, watching.beforeUnits()) : low;
    }

    /**
     * The high end of the band.
     *
     * @param watching what the watch has seen of the ramp
     * @param nowTick the ticker's reading
     * @return the level, in units
     */
    public static double high(RampView.Watching watching, long nowTick) {
        double high = Double.NEGATIVE_INFINITY;
        if (watching.aimPrev() != null) {
            high = Math.max(high, watching.aimPrev());
        }
        if (watching.aimLast() != null) {
            high = Math.max(high, watching.aimLast());
        }
        return spanCounts(watching.history(), nowTick) ? Math.max(high, watching.beforeHigh()) : high;
    }

    /** Before an aim has landed, or while the only one is still reportable. */
    private static boolean spanCounts(AimHistory history, long nowTick) {
        List<AimHistory.Landed> landed = history.landed();
        return landed.isEmpty() || landed.size() == 1 && !history.pruned() && landed.get(0).reportableAt(nowTick);
    }
}
