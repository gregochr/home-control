package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

import org.gregochr.home.platform.core.state.CancelReason;

/**
 * {@code DELETE}: it cancels the ramp and the pending ramp commands of a key at once, makes no device call, and
 * holds a device that glides where it is (STEP-9 2.9). Every method runs under the queue's lock.
 */
final class RampDeletes {

    /** A glide with more than this to run when a ramp is deleted is held where it is. */
    private static final Duration HOLD_MARGIN = Duration.ofSeconds(2);

    private final RampLane lane;
    private final QueueDependencies deps;
    private final RampPending pending;
    private final RampPoints points;
    private final Function<CommandSpec, QueuedCommand> pointMaker;

    RampDeletes(RampLane lane, QueueDependencies deps, RampPending pending, RampPoints points,
            Function<CommandSpec, QueuedCommand> pointMaker) {
        this.lane = lane;
        this.deps = deps;
        this.pending = pending;
        this.points = points;
        this.pointMaker = pointMaker;
    }

    /**
     * Cancels the ramp and the pending ramp commands of the key.
     *
     * @param rampKey the key, or null for every ramp
     * @return what was cancelled, or why nothing was
     */
    RampCommands.Cancellation delete(String rampKey) {
        ActiveRamp active = lane.active();
        long nowTick = deps.ticker().getAsLong();
        boolean installed = active != null && (rampKey == null || active.hasKey(rampKey));
        if (installed && active.committed()) {
            pending.cancelKey(rampKey, CancelReason.DELETED);
            return new RampCommands.Cancellation.Ending(active.id());
        }
        List<QueuedCommand> cancelled = new ArrayList<>();
        if (installed) {
            RampView last = active.view();
            // A point running now may have sent a long transition whose end the ramp has not been told of yet.
            boolean hold = active.glidesBeyond(nowTick, HOLD_MARGIN) || (active.glides() && points.runs(active.id()));
            cancelled.add(active.command());
            lane.end(CancelReason.DELETED, null, active);
            if (hold) {
                holdAt(last, nowTick);
            }
        }
        pending.cancelKey(rampKey, CancelReason.DELETED).forEach(entry -> cancelled.add(entry.command()));
        return cancelled.stream().max(Comparator.comparingLong(QueuedCommand::sequence))
            .<RampCommands.Cancellation>map(newest -> new RampCommands.Cancellation.Cancelled(
                new CommandStatus(newest.id(), newest.spec().name(), CommandStatus.Phase.FINAL,
                    new Outcome.Cancelled(CancelReason.DELETED, null), newest.clientId(), newest.enqueuedAt(), null,
                    null)))
            .orElse(new RampCommands.Cancellation.NoRamp());
    }

    private void holdAt(RampView ramp, long nowTick) {
        RampPoint.Hold target = new RampPoint.Hold(ramp.unitsAt(nowTick), ramp.mirekAt(nowTick), ramp.family(),
            ramp.plan().changesBrightness());
        points.add(pointMaker.apply(RampPoint.hold(ramp.id(), nowTick, target)));
    }
}
