package org.gregochr.home.platform.core.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.ResourceId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What a {@link ResourceQueue} is made of before it holds any commands: its lock and the conditions on it, the view
 * that lock-free readers see, the worker thread, and the ways of running a change under the lock and publishing it.
 * The contents (the queue, the running command and the ramp lane) are the subclass's, and are touched only with the
 * lock held.
 */
abstract class LockedQueue {

    private static final Logger LOG = LoggerFactory.getLogger(LockedQueue.class);

    final ResourceId id;
    final TrackedLock lock;
    final Condition work;
    final Condition idle;
    /** What lock-free readers see, and whether shutdown gave up on the lock for good. */
    final PublishedView view = new PublishedView();
    volatile boolean closed;
    private final OutcomeStore outcomes;
    private final AtomicLong appliedSequence = new AtomicLong();
    private volatile Thread worker;

    LockedQueue(ResourceId id, LongSupplier ticker, OutcomeStore outcomes) {
        this.id = id;
        this.outcomes = outcomes;
        this.lock = new TrackedLock(ticker);
        this.work = lock.newCondition();
        this.idle = lock.newCondition();
    }

    /** Stores the current report with the recomputed desired and ramp. Holds the lock. */
    abstract void publishCurrent();

    /** Publishes what lock-free readers see, settling what is held if the queue was abandoned. Holds the lock. */
    abstract boolean refreshView();

    /** What the ramp lane left for after the lock is released. Holds the lock. */
    abstract List<Runnable> takeDeferred();

    /** True if a command or a point is waiting. Holds the lock. */
    abstract boolean hasWork();

    /** True if anything is queued or running. Holds the lock. */
    abstract boolean busy();

    /** What the scheduler calls when a settling value's time is up: {@code expireLocked} with the lock held. */
    final SettleExpiry settleExpiry(BiConsumer<CommandFamily, DesiredTracker.Entry> expireLocked) {
        return new SettleExpiry(id, lock, expireLocked);
    }

    ResourceId id() {
        return id;
    }

    /** Unlocks, then does what the ramp lane left for after the lock: none of it runs under a queue lock. */
    final void release() {
        List<Runnable> deferred = takeDeferred();
        lock.unlock();
        deferred.forEach(LockedQueue::runDeferred);
    }

    private static void runDeferred(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            LOG.error("A ramp follow-up failed", e);
        }
    }

    /** Runs a change of the queue under its lock, then publishes it and wakes the waiters. */
    final <T> T underLock(Supplier<T> change) {
        lock.lock();
        return committed(change);
    }

    /**
     * As {@link #underLock}, if the lock is had within {@code nanos} (none: only if it is free).
     *
     * @return what the change returned, or empty if the lock was not had
     */
    final <T> Optional<T> tryUnderLock(long nanos, Supplier<T> change) {
        try {
            if (nanos > 0 ? !lock.tryLock(nanos) : !lock.tryLock()) {
                return Optional.empty();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
        return Optional.of(committed(change));
    }

    private <T> T committed(Supplier<T> change) {
        try {
            T result = change.get();
            publishCurrent();
            work.signal();
            return result;
        } finally {
            refreshView();
            release();
            outcomes.wake();
        }
    }

    /** Waits for the queue to be empty with nothing running, or for the lock, for at most {@code nanos} each. */
    final boolean awaitIdle(long nanos) throws InterruptedException {
        long remaining = nanos;
        // A free lock is taken at once, even by an interrupted thread; only waiting for a busy one can be interrupted.
        if (!lock.tryLock() && !lock.tryLock(nanos)) {
            return false;
        }
        try {
            while (busy()) {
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

    /** Blocks the worker until a command or a point is queued or the queue is closed. */
    final void awaitWork() throws InterruptedException {
        lock.lock();
        try {
            while (!hasWork() && !closed) {
                lock.await(work);
            }
        } finally {
            lock.unlock();
        }
    }

    /** The sequence of the newest command this resource has applied, or 0. Lock-free. */
    final long appliedSequence() {
        return appliedSequence.get();
    }

    /** Notes that the command of this sequence has been applied; the number only ever rises. */
    final void raiseAppliedSequence(long sequence) {
        appliedSequence.accumulateAndGet(sequence, Math::max);
    }

    final boolean isClosed() {
        return closed;
    }

    /** Starts the worker thread, once; the thread must run a {@link QueueWorker} for this queue. */
    final void start(Thread thread) {
        if (worker != null) {
            throw new IllegalStateException("The worker for " + id.identity() + " is already started");
        }
        worker = thread;
        thread.start();
    }

    final Thread workerThread() {
        return worker;
    }

    final void interruptWorker() {
        Thread thread = worker;
        if (thread != null) {
            thread.interrupt();
        }
    }

    /** True unless the worker was started and has died while the queue is still open. */
    final boolean workerAlive() {
        Thread thread = worker;
        return thread == null || closed || thread.isAlive();
    }

    /** When the running command started, on the ticker, if one is running. Lock-free. */
    final OptionalLong runningSince() {
        return view.read().runningSince();
    }

    /** When the head was enqueued, on the ticker, if it is waiting with nothing running. Lock-free. */
    final OptionalLong headWaitingSince() {
        return view.read().headWaitingSince();
    }

    /** When the queue lock was taken, on the ticker, if something holds it right now. Lock-free. */
    final OptionalLong lockHeldSince() {
        return lock.heldSince();
    }

    /** Finds a command that is queued or running here, without the lock (see {@link QueueView#status}). */
    final Optional<CommandStatus> live(CommandId commandId) {
        return view.read().status(commandId);
    }

    /**
     * What this queue showed of a command when it was abandoned, while its outcome is still to be recorded, so that a
     * reader that finds none yet still knows the command. Once it is recorded this is empty for good: look in the
     * outcome history again after an empty answer. Lock-free.
     */
    final Optional<CommandStatus> droppedStatus(CommandId commandId) {
        QueueView dropped = view.dropped();
        return dropped.over(commandId) ? Optional.empty() : dropped.status(commandId);
    }

    /** Finds the acceptance sequence of a command that is queued or running here, without the lock. */
    final Optional<Long> sequenceOf(CommandId commandId) {
        return view.read().sequenceOf(commandId);
    }

    /** The commands queued or running here (never a ramp's points), as last published. Lock-free. */
    final List<QueuedCommand> pendingCommands() {
        QueueView seen = view.read();
        List<QueuedCommand> all = new ArrayList<>();
        if (seen.running() != null && !seen.running().internal()) {
            all.add(seen.running().command());
        }
        all.addAll(seen.queued());
        return all;
    }

    /**
     * Whether a ramp is installed here, or its command waits or runs, as last published. Lock-free. A command is
     * published before its enqueue returns, and each move of a ramp's command (queued, running, installed) is one
     * publication, so it is never missing in between.
     */
    final boolean rampAccepted() {
        return view.read().rampAccepted();
    }

    /** The ramp installed here, as last published. Lock-free. */
    final Optional<RampView> ramp() {
        return Optional.ofNullable(view.read().ramp());
    }
}
