package org.gregochr.home.platform.core.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.locks.Condition;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.time.Deadline;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One resource's command queue: commands run one at a time, in order, on a single worker.
 *
 * <p>The queue lock guards the queue, the running command and the settling values. Lock order (docs/STEP-2.md
 * "Concurrency rules"): this lock, then the state store's lock, never the reverse. Under this lock the queue calls
 * only the state store and the outcome store (which take their own short locks and call nothing out) and the
 * service's pure hooks. It never calls an executor or blocks, except in {@link Condition} waits. Outcome waiters
 * are woken after the lock is released.
 *
 * <p>Readers take no lock: every critical section ends by publishing an immutable {@link QueueView}, and the
 * {@link TrackedLock} notes when it was taken. A hook that holds the lock for ever stalls only this queue.
 */
final class ResourceQueue {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceQueue.class);

    private final ResourceId id;
    private final QueueDependencies deps;
    private final OutcomeStore outcomes;
    private final QueueConfig config;
    private final DesiredTracker tracker;
    private final Settler settler;
    private final QueueLinks links;
    private final TrackedLock lock;
    private final Condition work;
    private final Condition idle;
    private List<QueuedCommand> queued = new ArrayList<>();
    private RunningCommand running;
    private volatile boolean closed;
    private volatile Thread worker;
    /** What lock-free readers see, and whether shutdown gave up on the lock for good. */
    private final PublishedView view = new PublishedView();

    ResourceQueue(ResourceId id, QueueDependencies deps, OutcomeStore outcomes, QueueConfig config,
            QueueLinks links) {
        this.id = id;
        this.deps = deps;
        this.outcomes = outcomes;
        this.config = config;
        this.links = links;
        this.lock = new TrackedLock(deps.ticker());
        this.work = lock.newCondition();
        this.idle = lock.newCondition();
        this.settler = new Settler(deps, outcomes, id);
        this.tracker = new DesiredTracker(deps.projection(), deps.scheduler(), config.settleTimeout(),
            this::settleExpired);
    }

    ResourceId id() {
        return id;
    }

    /**
     * Publishes what lock-free readers see, under the lock at the end of every change, unless shutdown already
     * abandoned the queue. Publishing and abandoning are one atomic reference, so a command is either in the
     * snapshot the fallback settled or still held here, and then it is settled here.
     *
     * @return true if the queue was abandoned
     */
    private boolean refreshView() {
        boolean gone = view.publish(running, queued);
        if (gone) {
            settleWhatIsHeld();
        }
        return gone;
    }

    /** The queue was abandoned while this holder was stalled: what it holds is final. */
    private void settleWhatIsHeld() {
        dropLeftovers();
        deps.store().update(id, state -> state.withPendingCommandId(null).withDesired(null));
    }

    /** Drops what is queued and abandons what is running; the first settle of each command wins. */
    private void dropLeftovers() {
        queued.forEach(command -> settle(command, Outcomes.droppedStale()));
        queued = new ArrayList<>();
        if (running != null) {
            settler.settle(running.command(), Outcomes.abandoned(), running.startedAt());
            running = null;
        }
    }

    /**
     * Plans and commits a command. Everything that can fail runs before anything is changed, so a rejection or a
     * failing hook leaves the queue as it was. Its sequence and tick are taken in the inserting critical section.
     */
    void enqueue(QueuedCommand command) {
        lock.lock();
        try {
            if (closed) {
                throw Problems.shuttingDown();
            }
            PlanResult.Plan plan = planned(command.accepted(links.sequence().getAsLong(), deps.ticker().getAsLong()));
            if (closed) {
                throw Problems.shuttingDown();
            }
            queued = new ArrayList<>(plan.queue());
            plan.settled().forEach(settled -> settle(settled.command(), settled.outcome()));
            publish(reported());
            work.signal();
            signalIdle();
        } finally {
            refreshView();
            lock.unlock();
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
        Outcome.Executed result = started.execute(deps, config, links.ledger());
        if (!closed) {
            // An executor that left its interrupt flag set must not fail the next command; only shutdown interrupts.
            Thread.interrupted();
        }
        finish(started, result);
        return true;
    }

    /** Takes a report from the device, settles what it matches, and stores it with the recomputed desired. */
    void onReported(Object value) {
        lock.lock();
        try {
            tracker.settleOnReport(value);
            publish(value);
        } finally {
            lock.unlock();
        }
    }

    /** Gives up every settling value, then recomputes and emits. */
    void clearAllSettling() {
        lock.lock();
        try {
            tracker.clearAll();
            publish(reported());
        } finally {
            lock.unlock();
        }
    }

    /** Gives up the settling values of these families only, then recomputes and emits. */
    void clearSettling(Set<CommandFamily> families) {
        lock.lock();
        try {
            tracker.clear(families);
            publish(reported());
        } finally {
            lock.unlock();
        }
    }

    /**
     * Closes the queue (first, without the lock), drops what is queued and abandons the running command (it may
     * have been applied; its late result is ignored). If the lock is not had before {@code lockBy}, through any
     * interrupt, it is stuck: the commands still get final outcomes ({@link #settleWithoutLock}).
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
            lock.unlock();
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
        outcomes.wake();
    }

    /** Waits for the queue to be empty with nothing running, or for the lock, for at most {@code nanos} each. */
    boolean awaitIdle(long nanos) throws InterruptedException {
        long remaining = nanos;
        // A free lock is taken at once, even by an interrupted thread; only waiting for a busy one can be interrupted.
        if (!lock.tryLock() && !lock.tryLock(nanos)) {
            return false;
        }
        try {
            while (!queued.isEmpty() || running != null) {
                if (remaining <= 0) {
                    return false;
                }
                remaining = lock.awaitNanos(idle, remaining);
            }
            return true;
        } finally {
            lock.unlock();
        }
    }

    /** Blocks the worker until a command is queued or the queue is closed. */
    void awaitWork() throws InterruptedException {
        lock.lock();
        try {
            while (queued.isEmpty() && !closed) {
                lock.await(work);
            }
        } finally {
            lock.unlock();
        }
    }

    boolean isClosed() {
        return closed;
    }

    /** Starts the worker thread, once; the thread must run a {@link QueueWorker} for this queue. */
    void start(Thread thread) {
        if (worker != null) {
            throw new IllegalStateException("The worker for " + id.identity() + " is already started");
        }
        worker = thread;
        thread.start();
    }

    Thread workerThread() {
        return worker;
    }

    void interruptWorker() {
        Thread thread = worker;
        if (thread != null) {
            thread.interrupt();
        }
    }

    /** True unless the worker was started and has died while the queue is still open. */
    boolean workerAlive() {
        Thread thread = worker;
        return thread == null || closed || thread.isAlive();
    }

    /** When the running command started, on the ticker, if one is running. Lock-free. */
    OptionalLong runningSince() {
        return view.read().runningSince();
    }

    /** When the head was enqueued, on the ticker, if it is waiting with nothing running. Lock-free. */
    OptionalLong headWaitingSince() {
        return view.read().headWaitingSince();
    }

    /** When the queue lock was taken, on the ticker, if something holds it right now. Lock-free. */
    OptionalLong lockHeldSince() {
        return lock.heldSince();
    }

    /** Finds a command that is queued or running here, without the lock (see {@link QueueView#status}). */
    Optional<CommandStatus> live(CommandId commandId) {
        return view.read().status(commandId);
    }

    /** Takes the head and freezes its inputs in one critical section, or drops it if it is stale. */
    private Taken take() {
        lock.lock();
        try {
            if (closed || queued.isEmpty()) {
                return Taken.NONE;
            }
            QueuedCommand head = queued.removeFirst();
            Object reported = reported();
            Taken taken = begin(head, reported);
            publish(reported);
            signalIdle();
            return refreshView() ? Taken.NONE : taken;
        } finally {
            refreshView();
            lock.unlock();
        }
    }

    /** Starts the head, or ends it: a hook that throws fails that one command and never loses it. */
    private Taken begin(QueuedCommand head, Object reported) {
        // The wall-clock instant is read first and the ticker second, as before the abort deadlines became tickers.
        var now = deps.clock().instant();
        long tick = deps.ticker().getAsLong();
        try {
            if (head.staleAt(tick)) {
                settle(head, Outcomes.droppedStale());
                return Taken.DROPPED;
            }
            running = RunningCommand.freeze(head, now, tick, reported, tracker);
            return new Taken(true, running);
        } catch (RuntimeException e) {
            LOG.error("Command {} could not be started", head.id(), e);
            running = null;
            settle(head, Outcomes.failedInternally());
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
                settler.settle(finished.command(), result, finished.startedAt());
                settleResult(finished, result);
            } finally {
                publish(reported());
                signalIdle();
            }
        } finally {
            refreshView();
            lock.unlock();
        }
        outcomes.wake();
    }

    /** The outcome is already recorded: a failure to settle (a hook, the scheduler) is logged and settling skipped. */
    private void settleResult(RunningCommand finished, Outcome.Executed result) {
        if (result instanceof Outcome.Succeeded succeeded) {
            try {
                tracker.succeeded(finished, succeeded, reported());
            } catch (RuntimeException e) {
                LOG.error("Settling failed for command {}; its outcome is recorded", finished.command().id(), e);
            }
        }
    }

    /**
     * Runs on the shared scheduler, which must never wait for a queue lock. It takes the lock only if that is
     * free, and otherwise hands the expiry to its own virtual thread, which may wait. At most one exists per
     * settling family, it holds no carrier thread while parked, and on a closed queue it does nothing.
     */
    private void settleExpired(CommandFamily family, DesiredTracker.Entry entry) {
        if (lock.tryLock()) {
            try {
                expire(family, entry);
            } finally {
                lock.unlock();
            }
        } else {
            Thread.ofVirtual().name("settle-expiry-" + id.identity()).start(() -> {
                lock.lock();
                try {
                    expire(family, entry);
                } finally {
                    lock.unlock();
                }
            });
        }
    }

    /** Expires the entry if it is still the current one; the caller holds the lock. */
    private void expire(CommandFamily family, DesiredTracker.Entry entry) {
        if (closed) {
            return;
        }
        if (tracker.expire(family, entry)) {
            publish(reported());
        }
    }

    /** Records an outcome for a command that never started; the first settle of a command wins. */
    private void settle(QueuedCommand command, Outcome outcome) {
        settler.settle(command, outcome, null);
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
                removed.forEach(command -> settle(command, Outcomes.superseded(into)));
                queued = kept;
                publish(reported());
                signalIdle();
            }
            return new Sweep(removed.size(), before);
        } finally {
            refreshView();
            lock.unlock();
            outcomes.wake();
        }
    }

    /** The running command, if it is of the family and was accepted before {@code intoSequence}. Holds the lock. */
    private Optional<CommandId> runningBeforeLocked(CommandFamily family, long intoSequence) {
        return Optional.ofNullable(running)
            .map(RunningCommand::command)
            .filter(current -> acceptedBefore(current, family, intoSequence))
            .map(QueuedCommand::id);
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

    /** Finds the acceptance sequence of a command that is queued or running here, without the lock. */
    Optional<Long> sequenceOf(CommandId commandId) {
        return view.read().sequenceOf(commandId);
    }

    /** The reported value is only ever changed under this lock, so it is stable while the lock is held. */
    private Object reported() {
        return deps.store().get(id).reported();
    }

    /**
     * Stores the report with the recomputed desired (a failing hook is logged and desired left out). The ramp is not
     * the queue's to change, so the one in the store is kept.
     */
    private void publish(Object reported) {
        var next = tracker.state(reported, pendingCommandId(), running, queued);
        deps.store().update(id, state -> next.withRamp(state.ramp()));
        if (view.abandoned()) {
            settleWhatIsHeld();
        }
    }

    private String pendingCommandId() {
        if (!queued.isEmpty()) {
            return queued.getLast().id().toString();
        }
        return running == null ? null : running.command().id().toString();
    }

    private void signalIdle() {
        if (queued.isEmpty() && running == null) {
            idle.signalAll();
        }
    }
}
