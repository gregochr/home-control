package org.gregochr.home.platform.core.command;

/**
 * The band a two-aim watch (Sonos) judges a report by: the last two aims, and, in the place of an aim that has not
 * landed, the span of levels the ramp's rooms had before it ({@link RampStart#beforeHigh}). A span of one level is
 * the single level before the ramp.
 */
public final class WatchBand {

    private WatchBand() {
    }

    /**
     * The low end of the band.
     *
     * @param watching what the watch has seen of the ramp
     * @return the level, in units
     */
    public static double low(RampView.Watching watching) {
        return Math.min(prev(watching, watching.beforeUnits()), last(watching, watching.beforeUnits()));
    }

    /**
     * The high end of the band.
     *
     * @param watching what the watch has seen of the ramp
     * @return the level, in units
     */
    public static double high(RampView.Watching watching) {
        return Math.max(prev(watching, watching.beforeHigh()), last(watching, watching.beforeHigh()));
    }

    private static double prev(RampView.Watching watching, double before) {
        return watching.aimPrev() != null ? watching.aimPrev() : before;
    }

    private static double last(RampView.Watching watching, double before) {
        return watching.aimLast() != null ? watching.aimLast() : before;
    }
}
