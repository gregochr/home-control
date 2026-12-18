package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.Objects;
import java.util.function.LongSupplier;

import org.gregochr.home.hue.catalogue.GroupState;
import org.gregochr.home.platform.core.command.AimHistory;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.RampWatch;
import org.gregochr.home.platform.core.command.WatchResult;
import org.gregochr.home.platform.core.ramp.Scale;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * Tells a ramp's own report from an outside change (STEP-9 2.6). It is a pure hook on each group report. The queue
 * asks it only once the ramp's first call has landed (before that the lights are still as they were), and never while
 * the ramp is ending, so the off call that ends a ramp is not an outside change. It cancels, as
 * {@code external-change}, on:
 * <ul>
 *   <li>{@code on: false}, but only once a report has shown {@code on: true} since the ramp armed, so a stale merged
 *       event from before the first call landed can never cancel it;
 *   <li>a scene becoming active;
 *   <li>a brightness outside the aims that may still be reported, widened by the band.
 * </ul>
 * The bridge reports a transition's target at once (hardware probe 2), and then, while a long transition runs,
 * in-flight values from part-way through it (check 2 of step 9f: a 60 s glide of a wake ramp was still reported near
 * its start a minute in). Those can lag by most of a glide, so a report is judged against a window of time, not a
 * count of calls: every aim whose glide ends no more than {@link #REACH} before the report or later, the aim landed
 * just before them (where the oldest of those glides began), and every aim in doubt. The window therefore covers every
 * glide that may still be reported, and a value two glides stale is outside it. On a ramp of one-second steps it spans
 * about three seconds of the curve, so an outside change is as visible as before. The band absorbs the bridge's merging
 * of events.
 */
public final class HueRampWatch implements RampWatch {

    /** The band around the aims, in percent of brightness: 2 %. */
    private static final double BAND_PERCENT = 2.0;

    /** The band around the aims, in units of the bridge's 1 to 254 scale, when that is wider. */
    private static final double BAND_UNITS = 3.0;

    /** How long after its glide ends an aim may still be reported (merged events, a slow report). */
    static final Duration REACH = Duration.ofSeconds(3);

    private static final long REACH_NANOS = Ticker.nanos(REACH);

    private static final WatchResult EXTERNAL = new WatchResult.Cancel(CancelReason.EXTERNAL_CHANGE);

    private final LongSupplier ticker;

    /**
     * Creates the watch.
     *
     * @param ticker the monotonic ticker the ramp's ticks are on, read as a report arrives
     */
    public HueRampWatch(LongSupplier ticker) {
        this.ticker = Objects.requireNonNull(ticker, "ticker");
    }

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
        if (outsideBand(group.brightness(), ramp, ticker.getAsLong())) {
            return EXTERNAL;
        }
        return Boolean.TRUE.equals(group.on()) && !ramp.observed() ? WatchResult.OBSERVED : WatchResult.NONE;
    }

    private static String sceneOf(Object report) {
        return report instanceof GroupState group ? group.activeScene() : null;
    }

    private static boolean outsideBand(Double brightness, RampView ramp, long nowTick) {
        if (brightness == null) {
            return false;
        }
        Scale scale = ramp.plan().scale();
        double band = bandUnits(scale);
        double units = scale.toUnits(brightness);
        AimHistory.Span span = ramp.watching().history().reach(ramp.beforeUnits(), nowTick, REACH_NANOS);
        return units < span.low() - band || units > span.high() + band;
    }

    /** The width of the band around the aims: 2 % or 3 units, whichever is larger. */
    static double bandUnits(Scale scale) {
        return Math.max(BAND_PERCENT * scale.unitsPerValue(), BAND_UNITS);
    }
}
