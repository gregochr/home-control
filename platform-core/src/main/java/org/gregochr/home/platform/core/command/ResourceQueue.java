package org.gregochr.home.platform.core.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.time.Deadline;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One resource's command queue: commands run one at a time, in order, on a single worker.
 *
 * <p>The queue lock guards the queue, the running command, the settling values and the ramp lane. Lock order
 * (docs/STEP-2.md "Concurrency rules"): this lock, then the state store's lock, never the reverse. Under this lock
 * the queue calls only the state store and the outcome store (which take their own short locks and call nothing out)
 * and the service's pure hooks. It never calls an executor or blocks, except in condition waits. What must happen
 * once the lock is gone (waking waiters, telling the ramp runner) is done after it is released. The one edge that
 * leaves the lock is to the {@link CommandQueues} monitor, taken to look another queue up for a lock-free read of its
 * published view (the ramp link); the monitor is never held while a queue lock is taken, so no cycle forms.
 *
 * <p>Readers take no lock: every critical section ends by publishing an immutable {@link QueueView}, and the
 * {@link TrackedLock} notes when it was taken. A hook that holds the lock for ever stalls only this queue. The lock,
 * the view and the worker are {@link LockedQueue}'s.
 */
final class ResourceQueue extends LockedQueue {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceQueue.class);
    private static final String POINT_CLIENT = "ramp";

    private final QueueDependencies deps;
    private final OutcomeStore outcomes;
    private final QueueConfig config;
    private final DesiredTracker tracker;
    private final Settler settler;
    private final QueueLinks links;
    private final RampLane lane;
    private List<QueuedCommand> queued = new ArrayList<>();
    private RunningCommand running;

    ResourceQueue(ResourceId id, QueueDependencies deps, OutcomeStore outcomes, QueueConfig config,
            QueueLinks links) {
        super(id, deps.ticker(), outcomes);
        this.deps = deps;
        this.outcomes = outcomes;
        this.config = config;
        this.links = links;
        this.settler = new Settler(deps, outcomes, id);
        this.lane = new RampLane(deps, config, settler, id, links, this::newPoint);
        this.tracker = new DesiredTracker(deps.projection(), deps.scheduler(), config.settleTimeout(),
            new SettleExpiry(id, lock, this::expire)::expired);
    }

    /** The ramp command a re-post is the same as, if one is installed or waiting here. */
    Optional<CommandId> existingRamp(QueuedCommand command) {
        return underLock(() -> lane.existing(command));
    }

    /** The ramp lane, which only a holder of the lock may touch. */
    RampLane lane() {
        return lane;
    }

    @Override
    void publishCurrent() {
        publish(reported());
    }

    @Override
    List<Runnable> takeDeferred() {
        return lane.takeAfter();
    }

    @Override
    boolean hasWork() {
        return !queued.isEmpty() || !lane.noPoints();
    }

    @Override
    boolean busy() {
        return !queued.isEmpty() || running != null || !lane.noPoints();
    }

    /**
     * Publishes what lock-free readers see, under the lock at the end of every change, unless shutdown already
     * abandoned the queue. Publishing and abandoning are one atomic reference, so a command is either in the
     * snapshot the fallback settled or still held here, and then it is settled here.
     *
     * @return true if the queue was abandoned
     */
    @Override
    boolean refreshView() {
        boolean gone = view.publish(running, queued, lane.points(), lane.view().orElse(null),
            lane.cancelledPending());
        if (gone) {
            settleWhatIsHeld();
        }
        return gone;
    }

    /** The queue was abandoned while this holder was stalled: what it holds is final. */
    private void settleWhatIsHeld() {
        dropLeftovers();
        deps.store().update(id, state -> state.withPendingCommandId(null).withDesired(null).withRamp(null));
    }

    /** Drops what is queued, abandons what is running and the ramp; the first settle of each command wins. */
    private void dropLeftovers() {
        queued.forEach(command -> settle(command, lane.cancelMark(command).<Outcome>map(mark -> mark)
            .orElseGet(Outcomes::droppedStale)));
        queued = new ArrayList<>();
        if (running != null) {
            if (!running.internal()) {
                QueuedCommand command = running.command();
                settler.settle(command, lane.cancelMark(command).<Outcome>map(mark -> mark)
                    .orElseGet(Outcomes::abandoned), running.startedAt());
                lane.releaseMark(command.id());
            }
            running = null;
        }
        lane.abandon();
    }

    /**
     * Plans and commits a command. Everything that can fail runs before anything is changed, so a rejection or a
     * failing hook leaves the queue as it was. Its sequence and tick are taken in the inserting critical section.
     *
     * @return the command's ID, or the ID of the ramp it re-posts
     */
    CommandId enqueue(QueuedCommand command) {
        lock.lock();
        try {
            if (closed) {
                throw Problems.shuttingDown();
            }
            Optional<CommandId> existing = lane.existing(command);
            if (existing.isPresent()) {
                return existing.get();
            }
            QueuedCommand numbered = command.accepted(links.sequence().getAsLong(), deps.ticker().getAsLong());
            PlanResult.Plan plan = planned(numbered);
            if (closed) {
                throw Problems.shuttingDown();
            }
            queued = new ArrayList<>(plan.queue());
            plan.settled().forEach(settled ->
                settle(settled.command(), lane.unstarted(settled.command(), settled.outcome())));
            lane.accepted(numbered, plan.settled());
            publish(reported());
            work.signal();
            signalIdle();
            return command.id();
        } finally {
            refreshView();
            release();
            outcomes.wake();
        }
    }

    private PlanResult.Plan planned(QueuedCommand command) {
        if (!(QueuePlanner.plan(queued, command) instanceof PlanResult.Plan plan)) {
            throw Problems.queueFull(id);
        }
        plan.settled().forEach(settled ->
            settled.outcome().event(settled.command().id(), settled.command().spec().name()));
        return plan;
    }

    /**
     * Runs the head of the queue, if there is one, and returns when it is done. The worker calls this in a loop.
     *
     * @return true if a command was run or dropped, false if there was nothing to do (or the queue is closed)
     */
    boolean runNext() {
        Taken taken = take();
        RunningCommand started = taken.running();
        if (started == null) {
            if (taken.handled()) {
                outcomes.wake();
            }
            return taken.handled();
        }
        if (view.abandoned()) {
            return true;
        }
        markNudge(started);
        Outcome.Executed result = started.execute(deps, config, links.ledger());
        if (!closed) {
            // An executor that left its interrupt flag set must not fail the next command; only shutdown interrupts.
            Thread.interrupted();
        }
        finish(started, result);
        return true;
    }

    /** The nudge about to run tells the ramps it is a member of; a failing ledger must not stop the worker. */
    private void markNudge(RunningCommand started) {
        if (started.internal() || !links.ramps().anyRamp()) {
            return;
        }
        try {
            links.ramps().mark(id, started.command().spec(), started.command().id());
        } catch (RuntimeException e) {
            LOG.error("Command {} could not mark the ramps it nudges", started.command().id(), e);
        }
    }

    /** Takes a report from the device, settles what it matches, lets a ramp's watch judge it, and stores it. */
    void onReported(Object value) {
        lock.lock();
        try {
            Object previous = reported();
            tracker.settleOnReport(value);
            lane.reactions().watch(previous, value);
            publish(value);
        } finally {
            refreshView();
            release();
            outcomes.wake();
        }
    }

    /** Gives up every settling value, then recomputes and emits. */
    void clearAllSettling() {
        underLock(() -> {
            tracker.clearAll();
            return Boolean.TRUE;
        });
    }

    /** Gives up the settling values of these families only, then recomputes and emits. */
    void clearSettling(Set<CommandFamily> families) {
        underLock(() -> {
            tracker.clear(families);
            return Boolean.TRUE;
        });
    }

    /**
     * Closes the queue (first, without the lock), drops what is queued and abandons the running command and the ramp
     * (they may have been applied; a late result is ignored). If the lock is not had before {@code lockBy}, through
     * any interrupt, it is stuck: the commands still get final outcomes ({@link #settleWithoutLock}).
     */
    void abort(Deadline lockBy) {
        closed = true;
        if (!lock.tryLockThroughInterrupts(lockBy)) {
            LOG.error("The queue for {} is stuck: its lock could not be taken to drop its commands", id.identity());
            settleWithoutLock();
            return;
        }
        try {
            dropLeftovers();
            publish(reported());
        } finally {
            refreshView();
            work.signalAll();
            idle.signalAll();
            release();
            outcomes.wake();
        }
    }

    /**
     * Settles a stuck queue's commands without the lock: one atomic swap takes the published view and abandons the
     * queue for good, and exactly that snapshot is settled. A resumed holder cannot publish over the sentinel and
     * settles what it holds itself.
     */
    void settleWithoutLock() {
        settler.settleAll(view.abandon());
        lane.uncount();
        outcomes.wake();
    }

    /** Takes the head (the next point, or the next command) and freezes its inputs, or drops it if it is stale. */
    private Taken take() {
        lock.lock();
        try {
            if (closed || !hasWork()) {
                return Taken.NONE;
            }
            QueuedCommand head = lane.pointFirst(queued) ? lane.takePoint() : queued.removeFirst();
            Object reported = reported();
            Taken taken = begin(head, reported);
            publish(reported);
            signalIdle();
            return refreshView() ? Taken.NONE : taken;
        } finally {
            refreshView();
            release();
        }
    }

    /** Starts the head, or ends it: a hook that throws fails that one command and never loses it. */
    private Taken begin(QueuedCommand head, Object reported) {
        // The wall-clock instant is read first and the ticker second, as before the abort deadlines became tickers.
        var now = deps.clock().instant();
        long tick = deps.ticker().getAsLong();
        try {
            if (lane.dropsBeforeStart(head)) {
                return Taken.DROPPED;
            }
            if (head.staleAt(tick)) {
                settle(head, lane.unstarted(head, Outcomes.droppedStale()));
                return Taken.DROPPED;
            }
            running = RunningCommand.freeze(head, now, tick, reported, tracker);
            lane.started(head);
            return new Taken(true, running);
        } catch (RuntimeException e) {
            LOG.error("Command {} could not be started", head.id(), e);
            running = null;
            if (head.spec() instanceof RampPoint point) {
                lane.startFailed(point);
            } else {
                settle(head, lane.unstarted(head, Outcomes.failedInternally()));
            }
            return Taken.DROPPED;
        }
    }

    private void finish(RunningCommand finished, Outcome.Executed result) {
        lock.lock();
        try {
            if (running != finished || view.abandoned()) {
                LOG.debug("Ignoring the late result of command {}: it was dropped at shutdown",
                    finished.command().id());
                return;
            }
            running = null;
            try {
                if (!lane.finished(finished, result)) {
                    settler.settle(finished.command(), result, finished.startedAt());
                    settleResult(finished, result);
                }
            } finally {
                publish(reported());
                signalIdle();
            }
        } finally {
            refreshView();
            release();
        }
        outcomes.wake();
    }

    /** The outcome is already recorded: a failure to settle (a hook, the scheduler) is logged and settling skipped. */
    private void settleResult(RunningCommand finished, Outcome.Executed result) {
        if (result instanceof Outcome.Succeeded) {
            raiseAppliedSequence(finished.command().sequence());
        }
        try {
            if (result instanceof Outcome.Succeeded succeeded) {
                tracker.succeeded(finished, succeeded, reported());
            }
        } catch (RuntimeException e) {
            LOG.error("Settling failed for command {}; its outcome is recorded", finished.command().id(), e);
        }
        try {
            lane.reactions().afterSettled(finished.command(), result);
        } catch (RuntimeException e) {
            LOG.error("The ramp could not follow command {}", finished.command().id(), e);
        }
    }

    /** Expires the entry if it is still the current one; the caller holds the lock. */
    private void expire(CommandFamily family, DesiredTracker.Entry entry) {
        if (!closed && tracker.expire(family, entry)) {
            publish(reported());
        }
    }

    /** Records an outcome for a command that never started; the first settle of a command wins. */
    private void settle(QueuedCommand command, Outcome outcome) {
        settler.settle(command, outcome, null);
        lane.releaseMark(command.id());
    }

    /** Removes the family's queued commands accepted before {@code into}; the running command is never touched. */
    Sweep supersedeQueued(CommandFamily family, CommandId into, long intoSequence) {
        lock.lock();
        try {
            List<QueuedCommand> kept = new ArrayList<>();
            List<QueuedCommand> removed = new ArrayList<>();
            for (QueuedCommand command : queued) {
                (acceptedBefore(command, family, intoSequence) ? removed : kept).add(command);
            }
            Optional<CommandId> before = runningBeforeLocked(family, intoSequence);
            if (!removed.isEmpty()) {
                removed.forEach(command -> settle(command, lane.unstarted(command, Outcomes.superseded(into))));
                queued = kept;
                publish(reported());
                signalIdle();
            }
            return new Sweep(removed.size(), before);
        } finally {
            refreshView();
            release();
            outcomes.wake();
        }
    }

    /** The running command, if it is of the family and was accepted before {@code intoSequence}. Holds the lock. */
    private Optional<CommandId> runningBeforeLocked(CommandFamily family, long intoSequence) {
        return Optional.ofNullable(running).filter(current -> !current.internal())
            .map(RunningCommand::command)
            .filter(current -> acceptedBefore(current, family, intoSequence))
            .map(QueuedCommand::id);
    }

    /** Whether a ramp is installed here, or its command waits or runs. */
    boolean rampAccepted() {
        lock.lock();
        try {
            return lane.accepted(queued, running);
        } finally {
            lock.unlock();
        }
    }

    /** Names the running command if it is of the family and was accepted before {@code intoSequence}. */
    Optional<CommandId> runningBefore(CommandFamily family, long intoSequence) {
        lock.lock();
        try {
            return runningBeforeLocked(family, intoSequence);
        } finally {
            lock.unlock();
        }
    }

    private static boolean acceptedBefore(QueuedCommand command, CommandFamily family, long intoSequence) {
        return command.sequence() < intoSequence && command.spec().family().filter(family::equals).isPresent();
    }

    /** A point for a ramp, numbered and stamped as a command is; the caller holds the lock. */
    private QueuedCommand newPoint(CommandSpec point) {
        return new QueuedCommand(point, new CommandId(deps.ids().get()), id, deps.clock().instant(), POINT_CLIENT,
            links.sequence().getAsLong(), deps.ticker().getAsLong());
    }

    /** The reported value is only ever changed under this lock, so it is stable while the lock is held. */
    private Object reported() {
        return deps.store().get(id).reported();
    }

    /**
     * Stores the report with the recomputed desired (a failing hook is logged and desired left out) and the ramp
     * member, which is computed here and nowhere else, from the ramp slot being published.
     */
    private void publish(Object reported) {
        var next = tracker.state(reported, pendingCommandId(), running, queued);
        var ramp = lane.view().map(RampView::state).orElse(null);
        deps.store().update(id, state -> next.withRamp(ramp));
        if (view.abandoned()) {
            settleWhatIsHeld();
        }
    }

    /** The newest queued or running command of a user: a ramp's point is never pending. */
    private String pendingCommandId() {
        if (!queued.isEmpty()) {
            return queued.getLast().id().toString();
        }
        return running == null || running.internal() ? null : running.command().id().toString();
    }

    private void signalIdle() {
        if (!busy()) {
            idle.signalAll();
        }
    }
}
