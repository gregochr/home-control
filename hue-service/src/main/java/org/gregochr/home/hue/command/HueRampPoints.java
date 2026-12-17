package org.gregochr.home.hue.command;

import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeResult;
import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.HueProblems;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.PointApplied;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.command.RampPoint;
import org.gregochr.home.platform.core.command.RampView;
import tools.jackson.databind.JsonNode;

/**
 * Runs the points of a ramp (STEP-9 2.3, 2.6): a step along the curve, the end that lands on the target, and the
 * detached hold that stops a glide where a deleted ramp left it. Each is one {@code grouped_light} PUT that takes one
 * group slot at the limiter like any command.
 *
 * <p>A point's body is built when the call is sent, after the limiter has given it its turn, so it aims at the curve's
 * value then and not when it joined the line. At that moment, too, it re-reads its fence (the ramp was cancelled
 * meanwhile, so it sends nothing) and takes the bridge's ramp budget (another ramp's call is in flight, so it is
 * skipped and the next resample covers it). Skipped is a {@code Succeeded} that carries no {@link PointApplied}, which
 * the ramp ignores; an end that did not land is tried again.
 */
final class HueRampPoints {

    private static final Outcome.Executed SKIPPED = new Outcome.Succeeded(true, null);

    private final BridgeClient client;
    private final BridgeOutcomes outcomes;
    private final HueRampPacer pacer;

    HueRampPoints(BridgeClient client, BridgeOutcomes outcomes, HueRampPacer pacer) {
        this.client = client;
        this.outcomes = outcomes;
        this.pacer = pacer;
    }

    Outcome.Executed run(QueuedCommand command, ExecutionContext context, Catalogue current)
            throws InterruptedException {
        RampPoint point = (RampPoint) command.spec();
        Optional<Catalogue.Group> group = current.group(context.resource());
        if (group.isEmpty() || group.get().groupedLightId() == null) {
            pacer.release(point.rampId());
            return new Outcome.Failed(HueProblems.unknown("The group is no longer on the bridge"));
        }
        String groupedLight = group.get().groupedLightId();
        if (point.kind() == RampPoint.Kind.HOLD) {
            return hold(point, groupedLight, context);
        }
        Optional<RampView> found = context.ledger().ramp(context.resource())
            .filter(ramp -> ramp.id().equals(point.rampId()));
        if (point.fenced() || found.isEmpty()) {
            pacer.release(point.rampId());
            return SKIPPED;
        }
        RampView ramp = found.get();
        if (point.kind() == RampPoint.Kind.END && ramp.noop() && !RampCalls.offAtEnd(ramp)) {
            long now = context.ticker().getAsLong();
            pacer.release(ramp.id());
            return new Outcome.Succeeded(false, new PointApplied(RampCalls.aimAt(ramp, ramp.plan().toUnits()),
                ramp.plan().mirekTo(), false, now));
        }
        return step(point, ramp, groupedLight, context, current);
    }

    private Outcome.Executed step(RampPoint point, RampView ramp, String groupedLight, ExecutionContext context,
            Catalogue current) throws InterruptedException {
        int active = Math.max(1, ActiveRamps.running(context.ledger(), current,
            context.ticker().getAsLong()));
        AtomicReference<PointApplied> sent = new AtomicReference<>();
        long since = outcomes.mark();
        BridgeResult<JsonNode> result;
        try {
            result = client.putGroupedLight(groupedLight, () -> atSend(point, ramp, context, active, sent),
                context.runDeadline());
        } finally {
            pacer.release(ramp.id());
        }
        Outcome.Executed outcome = outcomes.settle(result, since);
        return result instanceof BridgeResult.Ok<JsonNode> && sent.get() != null
            ? new Outcome.Succeeded(false, sent.get()) : outcome;
    }

    /** Builds the call once it has its turn: null if the point is fenced or the budget is another ramp's. */
    private JsonNode atSend(RampPoint point, RampView ramp, ExecutionContext context, int active,
            AtomicReference<PointApplied> sent) {
        CommandId id = ramp.id();
        if (point.fenced() || !pacer.tryHold(id)) {
            return null;
        }
        long now = context.ticker().getAsLong();
        OptionalLong last = pacer.lastSent(id);
        RampCalls.Call call = RampCalls.plan(ramp, point.kind(), now, active, last);
        sent.set(call.applied());
        context.ledger().pointAimed(context.resource(), id, call.applied().units());
        pacer.sent(id, now);
        return call.body();
    }

    /** Stops the glide where the deleted ramp had it. It passes the limiter, not the ramp budget. */
    private Outcome.Executed hold(RampPoint point, String groupedLight, ExecutionContext context)
            throws InterruptedException {
        RampPoint.Hold target = point.target().orElseThrow();
        long since = outcomes.mark();
        BridgeResult<JsonNode> result = client.putGroupedLight(groupedLight,
            () -> point.fenced() ? null : RampBodies.call(false,
                target.sendsLevel() ? HueScales.BRIGHTNESS.toValue(target.units()) : null, target.mirek(), 0),
            context.runDeadline());
        return outcomes.settle(result, since);
    }
}
