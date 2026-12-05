package org.gregochr.home.platform.core.command;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.ResourceState;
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
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition work = lock.newCondition();
    private final Condition idle = lock.newCondition();
    private List<QueuedCommand> queued = new ArrayList<>();
    private RunningCommand running;
    private volatile boolean closed;
    private volatile Thread worker;

    ResourceQueue(ResourceId id, QueueDependencies deps, OutcomeStore outcomes, QueueConfig config) {
        this.id = id;
        this.deps = deps;
        this.outcomes = outcomes;
        this.config = config;
        this.tracker = new DesiredTracker(deps.projection(), deps.scheduler(), config.settleTimeout(),
            this::settleExpired);
    }

    ResourceId id() {
        return id;
    }

    /** Plans and commits a command; throws a rejection for a full or closed queue, with nothing recorded. */
    void enqueue(QueuedCommand command) {
        lock.lock();
        try {
            if (closed) {
                throw Problems.shuttingDown();
            }
            if (!(QueuePlanner.plan(queued, command) instanceof PlanResult.Plan plan)) {
                throw Problems.queueFull(id);
            }
            queued = new ArrayList<>(plan.queue());
            plan.settled().forEach(this::settle);
            publish(reported());
            work.signal();
        } finally {
            lock.unlock();
        }
        outcomes.wake();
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
        ExecutionContext context = new ExecutionContext(started.before(), started.target(), id,
            deps.clock(), started.startedAt().plus(config.maxRun()));
        finish(started, GuardedExecution.run(deps.executor(), started.command(), context));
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

    /** Stops taking heads and drops everything queued or running; the running command's late result is ignored. */
    void abort() {
        lock.lock();
        try {
            closed = true;
            queued.forEach(this::dropped);
            queued = new ArrayList<>();
            if (running != null) {
                dropped(running.command());
                running = null;
            }
            publish(reported());
            work.signalAll();
            idle.signalAll();
        } finally {
            lock.unlock();
        }
        outcomes.wake();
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
                return Optional.of(running.command().status(true));
            }
            return queued.stream()
                .filter(command -> command.id().equals(commandId))
                .findFirst()
                .map(command -> command.status(false));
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
            Instant now = deps.clock().instant();
            Object reported = reported();
            Taken take = Taken.DROPPED;
            if (head.staleAt(now)) {
                settle(head, new Outcome.DroppedStale());
            } else {
                running = RunningCommand.freeze(head, now, reported, tracker);
                take = new Taken(true, running);
            }
            publish(reported);
            signalIdle();
            return take;
        } finally {
            lock.unlock();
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
            if (result instanceof Outcome.Succeeded succeeded) {
                tracker.succeeded(finished, succeeded);
            }
            settle(finished.command(), result);
            publish(reported());
            signalIdle();
        } finally {
            lock.unlock();
        }
        outcomes.wake();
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
        settle(command, new Outcome.DroppedStale());
    }

    private void settle(Settled settled) {
        settle(settled.command(), settled.outcome());
    }

    private void settle(QueuedCommand command, Outcome outcome) {
        outcomes.record(command, outcome);
        deps.store().publishCommand(id, outcome.event(command.id(), command.spec().name()));
    }

    /** The reported value is only ever changed under this lock, so it is stable while the lock is held. */
    private Object reported() {
        return deps.store().get(id).reported();
    }

    private void publish(Object reported) {
        Map<String, Object> desired = tracker.fold(reported, running, queued);
        String pending = pendingCommandId();
        deps.store().update(id, state -> new ResourceState(reported, desired, pending));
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
