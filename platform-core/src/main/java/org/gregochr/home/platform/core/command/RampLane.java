package org.gregochr.home.platform.core.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
    private final QueueLinks links;
    private final Function<CommandSpec, QueuedCommand> pointMaker;
    private final long markLimit;
    private final RampPending pending = new RampPending();
    private final RampPoints points = new RampPoints();
    private final ResourceId id;
    private final List<Runnable> after = new ArrayList<>();
    private final RampReactions reactions;
    private final RampInstaller installer;
    private ActiveRamp active;

    RampLane(QueueDependencies deps, QueueConfig config, Settler settler, ResourceId id, QueueLinks links,
            Function<CommandSpec, QueuedCommand> pointMaker) {
        this.deps = deps;
        this.settler = settler;
        this.links = links;
        this.id = id;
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

    /** Fills or empties the slot, and tells the link, so it always knows whether any queue holds a ramp. */
    private void put(ActiveRamp next) {
        if (next != null) {
            links.ramps().installed(id);
        } else {
            uncount();
        }
        active = next;
    }

    /** Counts this queue's ramp out of the link, once, whether the holder or the stuck-lock fallback gets here. */
    void uncount() {
        links.ramps().cleared(id);
    }

    // What lock-free readers see

    /** Whether a ramp is installed, or a ramp's command waits or runs here. */
    boolean accepted(List<QueuedCommand> queued, RunningCommand running) {
        return view().isPresent() || queued.stream().anyMatch(command -> command.spec() instanceof RampCommand)
            || running != null && running.command().spec() instanceof RampCommand;
    }

    Optional<RampView> view() {
        return Optional.ofNullable(active).map(ActiveRamp::view);
    }

    List<QueuedCommand> points() {
        return points.snapshot();
    }

    boolean noPoints() {
        return points.isEmpty();
    }

    /** The ramp commands that were cancelled while they waited, with the outcome each must end as. */
    Map<CommandId, Outcome.Cancelled> cancelledPending() {
        return pending.cancelledOutcomes();
    }

    /** What a command cancelled while it waited must end as, if it was. */
    Optional<Outcome.Cancelled> cancelMark(QueuedCommand command) {
        return pending.cancelledOutcome(command);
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
            return point.fenced()
                || point.kind() != RampPoint.Kind.HOLD && (active == null || !active.id().equals(point.rampId()));
        }
        Optional<Outcome.Cancelled> cancelled = pending.cancelledOutcome(head);
        cancelled.ifPresent(outcome -> {
            pending.remove(head);
            settler.settle(head, outcome, null);
        });
        return cancelled.isPresent();
    }

    /**
     * What a command that will not start ends with: a ramp command's cancel mark wins over the reason it was dropped,
     * and its pending entry is gone, so a re-post is a fresh command. Any other command ends as given.
     */
    Outcome unstarted(QueuedCommand head, Outcome otherwise) {
        if (!(head.spec() instanceof RampCommand)) {
            return otherwise;
        }
        Outcome resolved = pending.cancelledOutcome(head).<Outcome>map(mark -> mark).orElse(otherwise);
        pending.remove(head);
        return resolved;
    }

    /** A point is about to run: it is the running point, and taking the end puts the ramp in its ending. */
    void started(QueuedCommand head) {
        if (head.spec() instanceof RampPoint point) {
            points.begin(point, head.sequence());
            if (point.kind() == RampPoint.Kind.END) {
                active.endTaken();
            }
        }
    }

    /**
     * A point could not be started (its inputs could not be read): it is no run, and the ramp may be issued another.
     * Nothing is settled, because a point has no outcome of its own.
     */
    void startFailed(RampPoint point) {
        if (active != null && active.id().equals(point.rampId())) {
            active.pointDropped();
        }
    }

    /**
     * Queues a point for the ramp, unless it is not wanted: the runner has stopped, the ramp is not the installed
     * one, a point of it is already waiting or running, or the ramp is at its end and this is not the end.
     */
    void acceptPoint(RampPoint spec) {
        if (links.ramps().stopped() || active == null || !active.id().equals(spec.rampId())
                || active.pointInFlight() || active.ending() && spec.kind() == RampPoint.Kind.STEP) {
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
     * installed; neither is settled as an outcome. A ramp command that was cancelled while it waited ends as the
     * cancel says, whatever its starter returned.
     *
     * @return true if the command is dealt with here, so the queue settles nothing
     */
    boolean finished(RunningCommand finished, Outcome.Executed result) {
        QueuedCommand command = finished.command();
        if (command.spec() instanceof RampPoint point) {
            finishedPoint(point, result);
            return true;
        }
        Optional<Outcome.Cancelled> cancelled = pending.cancelledOutcome(command);
        if (cancelled.isPresent()) {
            pending.remove(command);
            settler.settle(command, cancelled.get(), finished.startedAt());
            return true;
        }
        if (RampInstaller.starts(result)) {
            put(installer.install(finished, result, active));
            return true;
        }
        pending.remove(command);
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
            complete(ramp, new Outcome.Failed(ramp.committed() ? Problems.pauseFailed(ramp.lastProblem())
                : Problems.endFailed(ramp.lastProblem())));
        }
    }

    private void complete(ActiveRamp ramp, Outcome outcome) {
        CommandId rampId = ramp.id();
        QueuedCommand command = ramp.command();
        var startedAt = ramp.startedAt();
        put(null);
        points.dropRamp(rampId);
        settler.settle(command, outcome, startedAt);
        after.add(() -> links.ramps().forget(rampId));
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
        end(reason, by, ramp, false);
    }

    /**
     * Ends the ramp that a newcomer replaces. The queue keeps its place in the ramp limit: the count must not drop
     * while the queue is about to hold a ramp again, or another queue could take the slot in between.
     */
    void replace(CommandId by, ActiveRamp ramp) {
        end(CancelReason.REPLACED, by, ramp, true);
    }

    private void end(CancelReason reason, CommandId by, ActiveRamp ramp, boolean keepSlot) {
        CommandId rampId = ramp.id();
        QueuedCommand command = ramp.command();
        var startedAt = ramp.startedAt();
        if (keepSlot) {
            active = null;
        } else {
            put(null);
        }
        points.dropRamp(rampId);
        settler.settle(command, new Outcome.Cancelled(reason, by), startedAt);
        after.add(() -> links.ramps().forget(rampId));
    }

    /**
     * Ends the installed ramp, if it is the one the runner judged, because its device is gone or has been offline for
     * good. A ramp past its commit point cannot be cancelled, so it fails as its pause that never landed.
     *
     * @return true if the ramp was ended
     */
    boolean endJudged(CommandId rampId, CancelReason reason) {
        if (active == null || !active.id().equals(rampId)) {
            return false;
        }
        if (active.committed()) {
            complete(active, new Outcome.Failed(Problems.pauseFailed(active.lastProblem())));
        } else {
            end(reason, null, active);
        }
        return true;
    }

    /**
     * Fails the installed ramp, if it is the one the runner judged and its end has not landed within the grace, as its
     * end (or pause, past the commit point) that never did. It needs no point to finish.
     */
    boolean failExpiredEnd(CommandId rampId, long nowTick) {
        if (active == null || !active.id().equals(rampId) || !active.endGraceExpired(nowTick)) {
            return false;
        }
        complete(active, new Outcome.Failed(active.committed() ? Problems.pauseFailed(active.lastProblem())
            : Problems.endFailed(active.lastProblem())));
        return true;
    }

    /** Fails the installed ramp as one that could not replace an overlap, if it is the one named; frees its slot. */
    void giveWay(CommandId rampId) {
        if (active != null && active.id().equals(rampId)) {
            complete(active, new Outcome.Failed(Problems.rampEnding()));
        }
    }

    /**
     * Ends the installed ramp as cancelled, if it is the one named and, when a limit is given, accepted before it;
     * a ramp past its commit point is not cancelled.
     */
    CompletableFuture<Void> cancelInstalled(CommandId rampId, CancelReason reason, CommandId by,
            OptionalLong olderThan) {
        if (active != null && active.id().equals(rampId) && acceptedBefore(active.sequence(), olderThan)) {
            end(reason, by);
        }
        return points.done();
    }

    /**
     * Cancels the ramp and the pending ramp commands, and supersedes the holds. It is idempotent.
     *
     * @param before only ramps accepted before this sequence are pending-cancelled, or all if empty
     * @param olderThan only a ramp accepted before this sequence is cancelled at all, if present
     * @return completes when the running point, if any, has finished
     */
    CompletableFuture<Void> cancel(CancelReason reason, CommandId by, OptionalLong before, OptionalLong olderThan) {
        if (active != null && acceptedBefore(active.sequence(), olderThan)) {
            end(reason, by);
        }
        pending.cancel(reason, by, before, olderThan);
        points.supersedeHolds(hold -> true, olderThan);
        return points.done();
    }

    private static boolean acceptedBefore(long sequence, OptionalLong limit) {
        return limit.isEmpty() || sequence < limit.getAsLong();
    }

    /** Tells the installed ramp what the call about to be sent aims at; a ramp that is not installed is ignored. */
    void pointAimed(CommandId rampId, double units) {
        if (active != null && active.id().equals(rampId)) {
            active.aimed(units);
        }
    }

    /** Takes back the aims of the call in progress, which the device certainly did not apply. */
    void pointRefused(CommandId rampId) {
        if (active != null && active.id().equals(rampId)) {
            active.aimRefused();
        }
    }

    boolean commitPausing(CommandId rampId) {
        return active != null && active.id().equals(rampId) && active.commitPausing();
    }

    /** Lets the ramp know a command is being dropped, so a mark held for it is given back once the lock is gone. */
    void releaseMark(CommandId nudge) {
        // Always deferred, and looked at only then: a ramp that installs while this queue settles the nudge, before it
        // publishes, is raised before it is visible, so it is seen here (RampInstaller does the same for its marks).
        after.add(() -> {
            if (links.ramps().anyRamp()) {
                links.ramps().holding(nudge)
                    .forEach(ramp -> links.ledger().clearRebase(ramp.resource(), ramp.id(), nudge));
            }
        });
    }

    /** How long a mark, and the result of a nudge that may still be owed to one, is kept. */
    long markLimit() {
        return markLimit;
    }

    // Shutdown

    /**
     * Ends everything: every point is dropped, the ramp is abandoned. The pending commands are the queue's own, and a
     * ramp command that was cancelled while it waited keeps its mark, which still decides how it ends.
     */
    void abandon() {
        CompletableFuture<Void> done = points.clear();
        after.add(() -> done.complete(null));
        pending.all().stream().filter(entry -> !entry.cancelled())
            .forEach(entry -> pending.remove(entry.command()));
        if (active != null) {
            ActiveRamp ramp = active;
            put(null);
            settler.settle(ramp.command(), Outcomes.abandoned(), ramp.startedAt());
            after.add(() -> links.ramps().forget(ramp.id()));
        }
    }
}
