package org.gregochr.home.hue.command;

import org.gregochr.home.hue.catalogue.GroupState;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.RampWatch;
import org.gregochr.home.platform.core.command.WatchResult;
import org.gregochr.home.platform.core.ramp.Scale;
import org.gregochr.home.platform.core.state.CancelReason;

/**
 * Tells a ramp's own report from an outside change (STEP-9 2.6). It is a pure hook on each group report. The queue
 * asks it only once the ramp's first call has landed (before that the lights are still as they were), and never while
 * the ramp is ending, so the off call that ends a ramp is not an outside change. It cancels, as
 * {@code external-change}, on:
 * <ul>
 *   <li>{@code on: false}, but only once a report has shown {@code on: true} since the ramp armed, so a stale merged
 *       event from before the first call landed can never cancel it;
 *   <li>a scene becoming active;
 *   <li>a brightness outside the last two aims, widened by the band.
 * </ul>
 * The bridge reports a transition's target at once (hardware probe 2), so a report is the aim of the last call, and the
 * band absorbs the bridge's merging of events and the previous aim still on its way.
 */
public final class HueRampWatch implements RampWatch {

    /** The band around the aims, in percent of brightness: 2 %. */
    private static final double BAND_PERCENT = 2.0;

    /** The band around the aims, in units of the bridge's 1 to 254 scale, when that is wider. */
    private static final double BAND_UNITS = 3.0;

    private static final WatchResult EXTERNAL = new WatchResult.Cancel(CancelReason.EXTERNAL_CHANGE);

    @Override
    public WatchResult onReport(Object previous, Object reported, RampView ramp) {
        if (!(reported instanceof GroupState group)) {
            return WatchResult.NONE;
        }
        if (group.activeScene() != null && !group.activeScene().equals(sceneOf(previous))) {
            return EXTERNAL;
        }
        if (Boolean.FALSE.equals(group.on())) {
            return ramp.observed() ? EXTERNAL : WatchResult.NONE;
        }
        if (outsideBand(group.brightness(), ramp)) {
            return EXTERNAL;
        }
        return Boolean.TRUE.equals(group.on()) && !ramp.observed() ? WatchResult.OBSERVED : WatchResult.NONE;
    }

    private static String sceneOf(Object report) {
        return report instanceof GroupState group ? group.activeScene() : null;
    }

    private static boolean outsideBand(Double brightness, RampView ramp) {
        if (brightness == null) {
            return false;
        }
        Scale scale = ramp.plan().scale();
        double band = bandUnits(scale);
        double units = scale.toUnits(brightness);
        double low = Math.min(ramp.prevAim(), ramp.aim()) - band;
        double high = Math.max(ramp.prevAim(), ramp.aim()) + band;
        return units < low || units > high;
    }

    /** The width of the band around the aims: 2 % or 3 units, whichever is larger. */
    static double bandUnits(Scale scale) {
        return Math.max(BAND_PERCENT * scale.unitsPerValue(), BAND_UNITS);
    }
}
