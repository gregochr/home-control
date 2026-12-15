package org.gregochr.home.platform.core.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * The ramp lane of one resource's queue (STEP-9 2.3, ADR-0033): the installed ramp, the ramp commands that are pending
 * (queued or resolving), and the points. Every method runs under the queue's lock. What must happen once the lock is
 * released (telling the runner, cancelling an overlapping ramp, completing a future) is collected in {@link #takeAfter}
 * and run by the queue after it unlocks, so no queue lock is ever held with another. What a nudge, a report or a
 * {@code DELETE} does to the ramp is {@link RampReactions}'s.
 */
final class RampLane {

    private final QueueDependencies deps;
    private final Settler settler;
    private final ResourceId id;
    private final QueueLinks links;
    private final Function<CommandSpec, QueuedCommand> pointMaker;
    private final long markLimit;
    private final RampPending pending = new RampPending();
    private final RampPoints points = new RampPoints();
    private final List<Runnable> after = new ArrayList<>();
    private final RampReactions reactions;
    private final RampInstaller installer;
    private ActiveRamp active;

    RampLane(QueueDependencies deps, QueueConfig config, Settler settler, ResourceId id, QueueLinks links,
            Function<CommandSpec, QueuedCommand> pointMaker) {
        this.deps = deps;
        this.settler = settler;
        this.id = id;
        this.links = links;
        this.pointMaker = pointMaker;
        this.markLimit = Ticker.nanos(config.livenessLimit());
        this.reactions = new RampReactions(this, deps, id, links, pending, points, pointMaker);
        this.installer = new RampInstaller(deps, id, links, pending, settler, this);
    }

    /** What a nudge, a report or a {@code DELETE} does to the ramp. */
    RampReactions reactions() {
        return reactions;
    }

    /** The installed ramp's slot, or null. */
    ActiveRamp active() {
        return active;
    }

    /** Leaves something to do once the lock is released. */
    void defer(Runnable action) {
        after.add(action);
    }

    // What lock-free readers see

    Optional<RampView> view() {
        return Optional.ofNullable(active).map(ActiveRamp::view);
    }

    List<QueuedCommand> points() {
        return points.snapshot();
    }

    boolean noPoints() {
        return points.isEmpty();
    }

    /** What is left to do once the lock is released; call it under the lock, then run the actions after unlocking. */
    List<Runnable> takeAfter() {
        List<Runnable> taken = List.copyOf(after);
        after.clear();
        return taken;
    }

    // Accepting commands

    /** The ramp command a re-post of the same key and body is the same as, if one is installed or pending. */
    Optional<CommandId> existing(QueuedCommand incoming) {
        if (!(incoming.spec() instanceof RampCommand spec)) {
            return Optional.empty();
        }
        if (active != null && active.matches(spec)) {
            return Optional.of(active.id());
        }
        return pending.matching(spec);
    }

    /**
     * A command has been planned into the queue. The commands the plan removed are no longer pending; a ramp command
     * becomes pending; and what the command does to the ramp, to a pending ramp and to a hold is acted on.
     */
    void accepted(QueuedCommand command, List<Settled> removed) {
        removed.forEach(settled -> pending.remove(settled.command()));
        if (active != null) {
            active.overriddenBy(command.spec()).ifPresent(reason -> end(reason, command.id()));
        }
        pending.cancelOverridden(command);
        points.supersedeHoldsOverriddenBy(command.spec());
        if (command.spec() instanceof RampCommand) {
            pending.add(command);
        }
    }

    // Starting commands and points

    /** Whether the queue's next command comes after the next point, which was accepted first. */
    boolean pointFirst(List<QueuedCommand> queued) {
        return !points.isEmpty() && (queued.isEmpty() || points.first().sequence() < queued.getFirst().sequence());
    }

    QueuedCommand takePoint() {
        return points.removeFirst();
    }

    /**
     * Ends a command that must not start: a point whose ramp is gone, or a ramp command cancelled while it waited
     * (settled here, without running its starter).
     *
     * @return true if the command is dropped
     */
    boolean dropsBeforeStart(QueuedCommand head) {
        if (head.spec() instanceof RampPoint point) {
            return point.fenced() || point.kind() != RampPoint.Kind.HOLD
                && (active == null || !active.id().equals(point.rampId()));
        }
        Optional<RampPending.Entry> entry = pending.find(head).filter(RampPending.Entry::cancelled);
        entry.ifPresent(cancelled -> {
            pending.remove(head);
            settler.settle(head, cancelled.outcome(), null);
        });
        return entry.isPresent();
    }

    /** A point is about to run: it is the running point, and taking the end puts the ramp in its ending. */
    void started(QueuedCommand head) {
        if (head.spec() instanceof RampPoint point) {
            points.begin(point);
            if (point.kind() == RampPoint.Kind.END) {
                active.endTaken();
            }
        }
    }

    /**
     * Queues a point for the ramp, unless it is not wanted: the ramp is not the installed one, a point of it is
     * already waiting or running, or the ramp is at its end and this is not the end.
     */
    void acceptPoint(RampPoint spec) {
        if (active == null || !active.id().equals(spec.rampId()) || active.pointInFlight()
                || active.ending() && spec.kind() == RampPoint.Kind.STEP) {
            return;
        }
        long now = deps.ticker().getAsLong();
        active.expireMarks(now, markLimit);
        active.issuing(now);
        points.add(pointMaker.apply(spec));
    }

    // Results

    /**
     * A command has finished running. A point's result is the ramp's business, and an ongoing ramp command is
     * installed; neither is settled as an outcome.
     *
     * @return true if the command is dealt with here, so the queue settles nothing
     */
    boolean finished(RunningCommand finished, Outcome.Executed result) {
        if (finished.command().spec() instanceof RampPoint point) {
            finishedPoint(point, result);
            return true;
        }
        if (RampInstaller.starts(result)) {
            active = installer.install(finished, result, active);
            return true;
        }
        pending.remove(finished.command());
        return false;
    }

    private void finishedPoint(RampPoint point, Outcome.Executed result) {
        CompletableFuture<Void> done = points.end();
        after.add(() -> done.complete(null));
        after.add(links.ramps()::poke);
        if (point.kind() == RampPoint.Kind.HOLD || active == null || !active.id().equals(point.rampId())) {
            return;
        }
        ActiveRamp ramp = active;
        ActiveRamp.Verdict verdict = ramp.pointDone(point.kind(), result, deps.ticker().getAsLong());
        if (verdict == ActiveRamp.Verdict.SUCCEEDED) {
            complete(ramp, new Outcome.Succeeded(ramp.noop(), null));
        } else if (verdict == ActiveRamp.Verdict.FAILED) {
            complete(ramp, new Outcome.Failed(Problems.endFailed(ramp.lastProblem())));
        }
    }

    private void complete(ActiveRamp ramp, Outcome outcome) {
        active = null;
        points.dropRamp(ramp.id());
        settler.settle(ramp.command(), outcome, ramp.startedAt());
        after.add(() -> links.ramps().forget(ramp.id()));
    }

    // Cancelling

    /** Ends the ramp, unless it is past its commit point. */
    void end(CancelReason reason, CommandId by) {
        if (active != null && !active.committed()) {
            end(reason, by, active);
        }
    }

    /** Ends the ramp as cancelled: the slot is cleared, its points dropped, and the runner forgets it. */
    void end(CancelReason reason, CommandId by, ActiveRamp ramp) {
        active = null;
        points.dropRamp(ramp.id());
        settler.settle(ramp.command(), new Outcome.Cancelled(reason, by), ramp.startedAt());
        after.add(() -> links.ramps().forget(ramp.id()));
    }

    /**
     * Cancels the ramp and the pending ramp commands, and supersedes the holds. It is idempotent.
     *
     * @param before only ramps accepted before this sequence are pending-cancelled, or all if empty
     * @param olderThan only a ramp accepted before this sequence is cancelled at all, if present
     * @return completes when the running point, if any, has finished
     */
    CompletableFuture<Void> cancel(CancelReason reason, CommandId by, OptionalLong before, OptionalLong olderThan) {
        if (active != null && (olderThan.isEmpty() || active.sequence() < olderThan.getAsLong())) {
            end(reason, by);
        }
        pending.cancel(reason, by, before, olderThan);
        points.supersedeHolds(hold -> true);
        return points.done();
    }

    /** The commit point of a Sonos end: false if the ramp is not the installed one, or is not at its end. */
    boolean commitPausing(CommandId rampId) {
        return active != null && active.id().equals(rampId) && active.commitPausing();
    }

    // Shutdown

    /** Ends everything: every point is dropped, the ramp is abandoned. The pending commands are the queue's own. */
    void abandon() {
        points.clear();
        pending.all().forEach(entry -> pending.remove(entry.command()));
        if (active != null) {
            ActiveRamp ramp = active;
            active = null;
            settler.settle(ramp.command(), Outcomes.abandoned(), ramp.startedAt());
            after.add(() -> links.ramps().forget(ramp.id()));
        }
    }
}
