package org.gregochr.home.platform.core.command;

import java.util.OptionalLong;
import java.util.function.Function;

import org.gregochr.home.platform.core.ResourceId;

/**
 * What the ramp lane does when something happens around the ramp (STEP-9 2.4, 2.5, 2.9): a nudge to the ramp's room
 * or to one of its members finishes, a device reports, or a {@code DELETE} comes. Every method runs under the queue's
 * lock, as the lane's do, and leaves what must wait for the lock's release to {@link RampLane#defer}.
 */
final class RampReactions {

    private final RampLane lane;
    private final QueueDependencies deps;
    private final ResourceId id;
    private final QueueLinks links;
    private final RampPending pending;
    private final RampDeletes deletes;

    RampReactions(RampLane lane, QueueDependencies deps, ResourceId id, QueueLinks links, RampPending pending,
            RampPoints points, Function<CommandSpec, QueuedCommand> pointMaker) {
        this.lane = lane;
        this.deps = deps;
        this.id = id;
        this.links = links;
        this.pending = pending;
        this.deletes = new RampDeletes(lane, deps, pending, points, pointMaker);
    }

    /** {@code DELETE}: cancels the ramp and the pending ramp commands of the key, and holds a gliding device. */
    RampCommands.Cancellation delete(String rampKey) {
        return deletes.delete(rampKey);
    }

    /** A command has succeeded or failed: a nudge moves the ramp it left (own room), or follows up a mark (member). */
    void afterSettled(QueuedCommand command, Outcome.Executed result) {
        if (lane.active() == null && pending.all().isEmpty() && !links.ramps().anyRamp()) {
            return;
        }
        if (result instanceof Outcome.Succeeded succeeded && succeeded.applied() != null) {
            nudged(command, succeeded.applied());
        }
        links.ramps().holding(command.id()).ifPresent(ramp -> lane.defer(() -> followUp(ramp, command, result)));
    }

    private void nudged(QueuedCommand command, Object applied) {
        ActiveRamp active = lane.active();
        if (active != null && command.spec().onRamp(active.view().family()) instanceof RampEffect.Rebase rebase) {
            if (!active.ending()) {
                active.rebase(rebase.unitsOf().applyAsInt(applied), deps.ticker().getAsLong());
            }
            active.raiseBase(id, command.sequence());
        }
        for (RampPending.Entry entry : pending.all()) {
            CommandFamily family = entry.command().spec().family().orElseThrow();
            if (command.spec().onRamp(family) instanceof RampEffect.Rebase rebase) {
                pending.rebase(rebase.unitsOf().applyAsInt(applied));
            }
        }
    }

    private void followUp(RampView ramp, QueuedCommand command, Outcome.Executed result) {
        CommandLedger ledger = links.ledger();
        if (result instanceof Outcome.Succeeded succeeded && succeeded.applied() != null
                && command.spec().onRamp(ramp.family()) instanceof RampEffect.Rebase rebase) {
            ledger.rebaseRamp(ramp.resource(), id, rebase.unitsOf().applyAsInt(succeeded.applied()), command.id());
        } else {
            ledger.clearRebase(ramp.resource(), command.id());
        }
    }

    void markRebase(ResourceId member, CommandId nudge) {
        ActiveRamp active = lane.active();
        if (active != null) {
            active.mark(nudge, member, deps.ticker().getAsLong());
        }
    }

    void rebase(ResourceId member, int units, CommandId nudge, OptionalLong nudgeSequence) {
        ActiveRamp active = lane.active();
        if (active == null) {
            return;
        }
        if (nudge != null) {
            active.unmark(nudge);
        }
        if (!active.ending()) {
            active.rebase(units, deps.ticker().getAsLong());
        }
        nudgeSequence.ifPresent(sequence -> active.raiseBase(member, sequence));
    }

    void clearRebase(CommandId nudge) {
        ActiveRamp active = lane.active();
        if (active != null) {
            active.unmark(nudge);
        }
    }

    /** Judges a report of the resource: the ramp on it, and each ramp it is a member of (deferred, off the lock). */
    void watch(Object previous, Object reported) {
        if (!links.ramps().anyRamp()) {
            return;
        }
        if (lane.active() != null) {
            applyOwn(links.ramps().judge(previous, reported, lane.active().view()));
        }
        for (RampView covering : links.ramps().covering(id)) {
            WatchResult verdict = links.ramps().judge(previous, reported, covering);
            lane.defer(() -> applyCovering(covering, verdict));
        }
    }

    private void applyOwn(WatchResult verdict) {
        ActiveRamp active = lane.active();
        if (verdict instanceof WatchResult.Cancel cancel) {
            lane.end(cancel.reason(), null);
        } else if (verdict instanceof WatchResult.Rebase rebase) {
            active.rebase(rebase.units(), deps.ticker().getAsLong());
        } else if (verdict instanceof WatchResult.Observed) {
            active.observed();
        }
    }

    private void applyCovering(RampView ramp, WatchResult verdict) {
        if (verdict instanceof WatchResult.Cancel cancel) {
            links.ledger().cancelRamp(ramp.resource(), cancel.reason(), null);
        } else if (verdict instanceof WatchResult.Rebase rebase) {
            links.ledger().rebaseRamp(ramp.resource(), id, rebase.units(), null);
        }
    }
}
