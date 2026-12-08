package org.gregochr.home.platform.core.command;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.ResourceId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One resource's command queue: commands run one at a time, in order, on a single worker.
 *
 * <p>The queue lock guards the queue, the running command and the settling values. Lock order (docs/STEP-2.md
 * "Concurrency rules"): this lock, then the state store's lock, never the reverse. Under this lock the queue calls
 * only the state store and the outcome store (which take their own short locks and call nothing out) and the
 * service's pure hooks. It never calls an executor, completes a future or blocks, except in
 * {@link Condition} waits, which release the lock. Outcome waiters are woken after the lock is released.
 */
final class ResourceQueue {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceQueue.class);

    private final ResourceId id;
    private final QueueDependencies deps;
    private final OutcomeStore outcomes;
    private final QueueConfig config;
    private final DesiredTracker tracker;
    private final LongSupplier sequence;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition work = lock.newCondition();
    private final Condition idle = lock.newCondition();
    private List<QueuedCommand> queued = new ArrayList<>();
    private RunningCommand running;
    private volatile boolean closed;
    private volatile Thread worker;

    ResourceQueue(ResourceId id, QueueDependencies deps, OutcomeStore outcomes, QueueConfig config,
            LongSupplier sequence) {
        this.id = id;
        this.deps = deps;
        this.outcomes = outcomes;
        this.config = config;
        this.sequence = sequence;
        this.tracker = new DesiredTracker(deps.projection(), deps.scheduler(), config.settleTimeout(),
            this::settleExpired);
    }

    ResourceId id() {
        return id;
    }

    /**
     * Plans and commits a command. Everything that can fail (the planner, the spec hooks, the invariants of a
     * merged spec, the outcome events) runs before anything is changed, so a rejection or a failing hook leaves
     * the queue exactly as it was. The command's acceptance sequence is taken here, under the lock, in the same
     * critical section that inserts it.
     */
    void enqueue(QueuedCommand command) {
        lock.lock();
        try {
            if (closed) {
                throw Problems.shuttingDown();
            }
            PlanResult.Plan plan = planned(command.accepted(sequence.getAsLong()));
            queued = new ArrayList<>(plan.queue());
            plan.settled().forEach(settled -> settle(settled.command(), settled.outcome()));
            publish(reported());
            work.signal();
            signalIdle();
        } finally {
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
        Outcome.Executed result = started.execute(deps, config);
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
    void clearSettling() {
        lock.lock();
        try {
            tracker.clearAll();
            publish(reported());
        } finally {
            lock.unlock();
        }
    }

    /**
     * Stops taking heads, drops everything queued and abandons the running command: it may have been applied. Its
     * late result is ignored.
     */
    void abort() {
        lock.lock();
        closed = true;
        try {
            queued.forEach(this::dropped);
            queued = new ArrayList<>();
            if (running != null) {
                settle(running.command(), Outcomes.abandoned(), running.startedAt());
                running = null;
            }
            publish(reported());
        } finally {
            work.signalAll();
            idle.signalAll();
            lock.unlock();
            outcomes.wake();
        }
    }

    /** Waits for the queue to be empty with nothing running. */
    boolean awaitIdle(long nanos) throws InterruptedException {
        long remaining = nanos;
        lock.lock();
        try {
            while (!queued.isEmpty() || running != null) {
                if (remaining <= 0) {
                    return false;
                }
                remaining = idle.awaitNanos(remaining);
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
                work.await();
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

    Optional<Instant> runningSince() {
        lock.lock();
        try {
            return Optional.ofNullable(running).map(RunningCommand::startedAt);
        } finally {
            lock.unlock();
        }
    }

    /** When the head was enqueued, if it is waiting with nothing running. */
    Optional<Instant> headWaitingSince() {
        lock.lock();
        try {
            if (running != null || queued.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(queued.getFirst().enqueuedAt());
        } finally {
            lock.unlock();
        }
    }

    /** Finds a command that is queued or running here. */
    Optional<CommandStatus> live(CommandId commandId) {
        lock.lock();
        try {
            if (running != null && running.command().id().equals(commandId)) {
                return Optional.of(running.status());
            }
            return queued.stream()
                .filter(command -> command.id().equals(commandId))
                .findFirst()
                .map(QueuedCommand::queuedStatus);
        } finally {
            lock.unlock();
        }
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
            Taken taken = begin(head, deps.clock().instant(), reported);
            publish(reported);
            signalIdle();
            return taken;
        } finally {
            lock.unlock();
        }
    }

    /** Starts the head, or ends it: a hook that throws fails that one command and never loses it. */
    private Taken begin(QueuedCommand head, Instant now, Object reported) {
        try {
            if (head.staleAt(now)) {
                settle(head, Outcomes.droppedStale());
                return Taken.DROPPED;
            }
            running = RunningCommand.freeze(head, now, reported, tracker);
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
            if (running != finished) {
                LOG.debug("Ignoring the late result of command {}: it was dropped at shutdown",
                    finished.command().id());
                return;
            }
            running = null;
            try {
                settle(finished.command(), result, finished.startedAt());
                settleResult(finished, result);
            } finally {
                publish(reported());
                signalIdle();
            }
        } finally {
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

    private void settleExpired(CommandFamily family, DesiredTracker.Entry entry) {
        lock.lock();
        try {
            if (tracker.expire(family, entry)) {
                publish(reported());
            }
        } finally {
            lock.unlock();
        }
    }

    private void dropped(QueuedCommand command) {
        settle(command, Outcomes.droppedStale());
    }

    /** Records an outcome for a command that never started. */
    private void settle(QueuedCommand command, Outcome outcome) {
        settle(command, outcome, null);
    }

    /** Records the outcome and emits the {@code command} event, both carrying the caller and the same times. */
    private void settle(QueuedCommand command, Outcome outcome, Instant startedAt) {
        Instant finishedAt = deps.clock().instant();
        outcomes.record(command, outcome, startedAt, finishedAt);
        deps.store().publishCommand(id, outcome.event(command.id(), command.spec().name())
            .withCaller(command.clientId(), command.enqueuedAt(), startedAt, finishedAt));
    }

    /**
     * Removes the queued commands of a family that were accepted before {@code into}, and says whether the running
     * command is one of them. The running command is never touched.
     */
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

    /**
     * Names the running command if it is of the family and was accepted before {@code intoSequence}; changes
     * nothing.
     */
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

    /** Finds the acceptance sequence of a command that is queued or running here. */
    Optional<Long> sequenceOf(CommandId commandId) {
        lock.lock();
        try {
            if (running != null && running.command().id().equals(commandId)) {
                return Optional.of(running.command().sequence());
            }
            return queued.stream()
                .filter(command -> command.id().equals(commandId))
                .findFirst()
                .map(QueuedCommand::sequence);
        } finally {
            lock.unlock();
        }
    }

    /** The reported value is only ever changed under this lock, so it is stable while the lock is held. */
    private Object reported() {
        return deps.store().get(id).reported();
    }

    /** Stores the report with the recomputed desired (a failing hook is logged and desired left out). */
    private void publish(Object reported) {
        var next = tracker.state(reported, pendingCommandId(), running, queued);
        deps.store().update(id, state -> next);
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
