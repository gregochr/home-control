package org.gregochr.home.platform.core.command;

import java.util.OptionalLong;
import java.util.function.Function;

import org.gregochr.home.platform.core.ResourceId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What the ramp lane does when something happens around the ramp (STEP-9 2.4, 2.5, 2.9): a nudge to the ramp's room
 * or to one of its members finishes, a device reports, or a {@code DELETE} comes. Every method runs under the queue's
 * lock, as the lane's do, and leaves what must wait for the lock's release to {@link RampLane#defer}.
 */
final class RampReactions {

    private static final Logger LOG = LoggerFactory.getLogger(RampReactions.class);

    private final RampLane lane;
    private final QueueDependencies deps;
    private final ResourceId id;
    private final QueueLinks links;
    private final RampDeletes deletes;

    RampReactions(RampLane lane, QueueDependencies deps, ResourceId id, QueueLinks links, RampPending pending,
            RampPoints points, Function<CommandSpec, QueuedCommand> pointMaker) {
        this.lane = lane;
        this.deps = deps;
        this.id = id;
        this.links = links;
        this.deletes = new RampDeletes(lane, deps, pending, points, pointMaker);
    }

    /** {@code DELETE}: cancels the ramp and the pending ramp commands of the key, and holds a gliding device. */
    RampCommands.Cancellation delete(String rampKey) {
        return deletes.delete(rampKey);
    }

    /**
     * A command has succeeded or failed: a nudge moves the ramp it left (own room), and a nudge that holds a mark on
     * a ramp is followed up whatever came of it, so a mark never outlives its nudge.
     */
    void afterSettled(QueuedCommand command, Outcome.Executed result) {
        try {
            if (result instanceof Outcome.Succeeded succeeded && succeeded.applied() != null) {
                long stamp = links.ramps().nextSettleStamp();
                if (!(command.spec() instanceof RampPoint)) {
                    // Kept whether or not a ramp is installed now: a ramp that installs next may find it gone.
                    links.ramps().settled(command, succeeded.applied(), deps.ticker().getAsLong(), lane.markLimit(),
                        stamp);
                }
                if (links.ramps().anyRamp()) {
                    nudged(command, succeeded.applied(), stamp);
                }
            }
        } finally {
            // Read once this queue has published, so a ramp that installs meanwhile either sees the nudge gone or is
            // seen here; the install does the same follow-up for a nudge that is gone, and whichever comes first
            // acts, because the follow-up is gated by the mark (RampInstaller).
            lane.defer(() -> links.ramps().holding(command.id())
                .forEach(ramp -> links.ramps().followUp(ramp, id, command.id())));
        }
    }

    /**
     * A command the ramp's own room has applied. A nudge accepted before a ramp that is still pending never moves it
     * (that ramp read the level afterwards); one that finishes while the ramp is installed does.
     */
    private void nudged(QueuedCommand command, Object applied, long settleStamp) {
        ActiveRamp active = lane.active();
        if (active != null && command.spec().onRamp(active.view().family()) instanceof RampEffect.Rebase rebase) {
            if (!active.ending()) {
                active.rebaseFrom(rebase.unitsOf().applyAsInt(applied), deps.ticker().getAsLong(), settleStamp);
            }
            active.raiseBase(id, command.sequence());
        }
    }

    void markRebase(CommandId rampId, ResourceId member, CommandId nudge) {
        ActiveRamp active = lane.active();
        if (active != null && active.id().equals(rampId) && active.hasMember(member)) {
            active.mark(nudge, member, deps.ticker().getAsLong());
        }
    }

    /**
     * Moves the ramp to the level a member's nudge left, if the ramp is still the one judged and the nudge's mark is
     * still held (a mark that expired means the nudge is no longer one the ramp was told of).
     */
    void rebase(CommandId rampId, ResourceId member, int units, CommandId nudge, OptionalLong nudgeSequence,
            long settleStamp) {
        ActiveRamp active = lane.active();
        if (active == null || !active.id().equals(rampId) || !active.hasMember(member)) {
            return;
        }
        if (nudge != null && !active.unmark(nudge)) {
            return;
        }
        if (!active.ending()) {
            active.rebaseFrom(units, deps.ticker().getAsLong(), settleStamp);
        }
        nudgeSequence.ifPresent(sequence -> active.raiseBase(member, sequence));
    }

    /**
     * Marks a nudge the install found after the ramp was visible, unless it has finished since: the read is made
     * here, under the lock, so a nudge that is gone is never marked after its own follow-up has passed.
     */
    void markIfPending(CommandId rampId, ResourceId member, CommandId nudge) {
        if (links.ramps().pendingOn(member).stream().anyMatch(pending -> pending.id().equals(nudge))) {
            markRebase(rampId, member, nudge);
        }
    }

    void clearRebase(CommandId rampId, CommandId nudge) {
        ActiveRamp active = lane.active();
        if (active != null && active.id().equals(rampId)) {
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
            // Stamped here, under this queue's lock, in the order nudges settle: a nudge's late follow-up cannot move
            // the ramp back past a level this report moved it to.
            long stamp = verdict instanceof WatchResult.Rebase ? links.ramps().nextSettleStamp() : 0L;
            lane.defer(() -> applyCovering(covering, verdict, stamp));
        }
    }

    private void applyOwn(WatchResult verdict) {
        ActiveRamp active = lane.active();
        if (verdict instanceof WatchResult.Cancel cancel) {
            lane.end(cancel.reason(), null);
        } else if (verdict instanceof WatchResult.Rebase rebase) {
            active.rebaseFrom(rebase.units(), deps.ticker().getAsLong(), links.ramps().nextSettleStamp());
        } else if (verdict instanceof WatchResult.Observed) {
            active.observed();
        }
    }

    private void applyCovering(RampView ramp, WatchResult verdict, long stamp) {
        if (verdict instanceof WatchResult.Cancel cancel) {
            // Not a command's cancel: the verdict is the watch's, on a report of the room (a regroup, a stop) read
            // against this very ramp, so it names no sequence and has no byCommandId.
            links.ledger().cancelInstalledRamp(ramp.resource(), ramp.id(), cancel.reason(), null, OptionalLong.empty());
        } else if (verdict instanceof WatchResult.Rebase rebase) {
            links.ramps().rebaseRamp(ramp.resource(), ramp.id(), id, rebase.units(), null, stamp);
        }
    }
}
