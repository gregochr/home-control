package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.OptionalLong;

import org.gregochr.home.platform.core.command.PointApplied;
import org.gregochr.home.platform.core.command.RampPoint;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.ramp.Point;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.gregochr.home.platform.core.ramp.Schedule;
import org.gregochr.home.platform.core.time.Ticker;
import tools.jackson.databind.JsonNode;

/**
 * Works out the call a ramp makes when it gets its slot at the bridge (STEP-9 2.6, "Resampling"). It is pure: the
 * ramp as published, the moment the call is sent and what the bridge's budget looks like decide the call.
 *
 * <p>When a ramp gets its slot at {@code now}:
 * <ol>
 *   <li>{@code next} is the later of {@code now + interval} and the ramp's next point after {@code now}, where
 *       {@code interval} is the measured time since this ramp's previous call, at least one second for each active
 *       ramp;
 *   <li>{@code next} is held to {@code now + MAX_TRANSITION_MS} (a longer gap becomes consecutive chords) and to the
 *       ramp's end;
 *   <li>the call aims at the curve's value at {@code next}, with a transition of {@code next - now}, at least 500 ms.
 * </ol>
 * A call that still has to turn the lights on carries {@code on: true} with no transition, so the lights are up at
 * once and then follow the curve. The end aims at the target exactly, or turns the lights off.
 */
final class RampCalls {

    private static final long TRANSITION_FLOOR_MS = Schedule.TRANSITION_FLOOR_MS;
    private static final long MAX_TRANSITION_NANOS = Ticker.nanos(Duration.ofMillis(Validation.MAX_TRANSITION_MS));
    private static final long SLOT_NANOS = Ticker.nanos(Duration.ofSeconds(1));
    private static final long OFF_NANOS = Ticker.nanos(Duration.ofMillis(RampBodies.OFF_TRANSITION_MS));
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private RampCalls() {
    }

    /**
     * The call to send, and what it tells the ramp once it has landed.
     *
     * @param body the JSON to send
     * @param applied what the ramp is told when the bridge accepts it
     */
    record Call(JsonNode body, PointApplied applied) {
    }

    /**
     * Tells whether the end of a ramp turns the lights off: it was asked to, or it goes to nothing.
     *
     * @param ramp the ramp
     * @return true if its end is the off call
     */
    static boolean offAtEnd(RampView ramp) {
        return ramp.thenOff() || ramp.plan().toUnits() <= 0;
    }

    /**
     * Plans a call along the curve or the end of the ramp.
     *
     * @param ramp the ramp as published
     * @param kind {@code STEP} or {@code END}
     * @param now the ticker's reading as the call is sent
     * @param activeRamps how many Hue ramps are running, at least one
     * @param lastSent when this ramp last sent a call, if it has
     * @return the call
     */
    static Call plan(RampView ramp, RampPoint.Kind kind, long now, int activeRamps, OptionalLong lastSent) {
        RampPlan plan = ramp.plan();
        if (kind == RampPoint.Kind.END && offAtEnd(ramp)) {
            return new Call(RampBodies.off(), new PointApplied(aimAt(ramp, plan.toUnits()), plan.mirekTo(), false,
                now + OFF_NANOS, OFF_NANOS));
        }
        boolean onCall = ramp.onPending();
        long next = kind == RampPoint.Kind.END || onCall ? now : next(ramp, now, activeRamps, lastSent);
        double units = kind == RampPoint.Kind.END ? plan.toUnits() : ramp.unitsAt(next);
        Integer mirek = kind == RampPoint.Kind.END ? plan.mirekTo() : ramp.mirekAt(next);
        return call(ramp, onCall, new Aim(units, mirek), now, next);
    }

    /**
     * The level a call is taken to aim at: the level it sends, or, for a ramp that never sends one, the level the
     * watch last expected, which the call leaves alone.
     *
     * @param ramp the ramp
     * @param units the level the call would send if the ramp moved it
     * @return the aim, in units
     */
    static double aimAt(RampView ramp, double units) {
        return ramp.plan().changesBrightness() ? units : ramp.aim();
    }

    /** What a call aims at: a brightness in units and a colour temperature, if the ramp moves one. */
    private record Aim(double units, Integer mirek) {
    }

    private static Call call(RampView ramp, boolean onCall, Aim aim, long now, long next) {
        RampPlan plan = ramp.plan();
        long transitionMs = onCall ? 0 : Math.max(TRANSITION_FLOOR_MS, (next - now) / NANOS_PER_MILLI);
        // The call that turns the lights on carries the ramp's own level: the lights are off, and there is no other.
        boolean sendsLevel = ramp.plan().changesBrightness() || onCall;
        Double brightness = sendsLevel ? plan.scale().toValue(aim.units()) : null;
        double aimedUnits = sendsLevel ? aim.units() : ramp.aim();
        return new Call(RampBodies.call(onCall, brightness, aim.mirek(), transitionMs),
            new PointApplied(aimedUnits, aim.mirek(), onCall, now + transitionMs * NANOS_PER_MILLI,
                transitionMs * NANOS_PER_MILLI));
    }

    private static long next(RampView ramp, long now, int activeRamps, OptionalLong lastSent) {
        long interval = activeRamps * SLOT_NANOS + lateness(ramp, now, lastSent);
        long next = Math.max(now + interval, nextPointTick(ramp, now));
        next = Math.min(next, now + MAX_TRANSITION_NANOS);
        return Math.max(now, Math.min(next, ramp.endTick()));
    }

    /**
     * How long past its due tick the call is being made: the ramp is due when the last call has landed and a slot
     * has passed since it was sent. Only that lateness is added to the interval, not the glide the last call asked
     * for, so a ramp that has had a long glide goes back to its normal step.
     */
    private static long lateness(RampView ramp, long now, OptionalLong lastSent) {
        long due = ramp.armed() ? ramp.landsAtTick() : ramp.startTick();
        if (lastSent.isPresent() && lastSent.getAsLong() + SLOT_NANOS - due > 0) {
            due = lastSent.getAsLong() + SLOT_NANOS;
        }
        return Math.max(0L, now - due);
    }

    /** The tick of the ramp's first point after {@code now}, or its end. */
    private static long nextPointTick(RampView ramp, long now) {
        for (Point point : ramp.schedule().points()) {
            long at = ramp.startTick() + point.offsetMs() * NANOS_PER_MILLI;
            if (at - now > 0) {
                return at;
            }
        }
        return ramp.endTick();
    }
}
