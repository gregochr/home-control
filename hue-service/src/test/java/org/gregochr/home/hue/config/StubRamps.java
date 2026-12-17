package org.gregochr.home.hue.config;

import java.util.List;
import java.util.Set;

import org.gregochr.home.hue.command.HueScales;
import org.gregochr.home.hue.command.RampRequest;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.PointApplied;
import org.gregochr.home.platform.core.command.RampClock;
import org.gregochr.home.platform.core.command.RampStart;
import org.gregochr.home.platform.core.ramp.RampPlan;

/** What the stub executor installs for a ramp, with no look at the bridge. */
final class StubRamps {

    private StubRamps() {
    }

    /** What a ramp point answers: it landed, and the device is already where it aimed. */
    static Outcome.Succeeded pointApplied(ExecutionContext context) {
        return new Outcome.Succeeded(true, new PointApplied(0.0, null, false, context.ticker().getAsLong()));
    }

    /** The ramp a posted request starts, without looking at the bridge: from defaults to 0 and the colour to 300. */
    static RampStart started(RampRequest request, ExecutionContext context) {
        Integer mirekFrom = request.mirekFrom() != null ? request.mirekFrom()
            : request.mirekTo() != null ? Integer.valueOf(300) : null;
        RampPlan plan = RampPlan.ofValues(request.curve(), HueScales.BRIGHTNESS,
            request.from() != null ? request.from() : 0.0, request.to(), mirekFrom, request.mirekTo(),
            request.durationMs());
        RampClock.Start start = RampClock.start(context, request.startAt());
        return new RampStart(request.rampKey(), request.fingerprint(), plan, start.startAt(), start.startTick(), 0.0,
            request.thenOff(), true, Set.of(), List.of());
    }
}
