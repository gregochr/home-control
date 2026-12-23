package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.time.Deadline;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Stops a service's queues, for {@link CommandQueues#shutdown}: drains them, drops what is left, and interrupts and
 * joins the workers. It logs as the queues do.
 */
final class QueueStop {

    private static final Logger LOG = LoggerFactory.getLogger(CommandQueues.class);
    private static final long DRAIN_SLICE_NANOS = 50_000_000L;
    private static final long JOIN_SLICE_NANOS = 1_000_000L;

    private QueueStop() {
    }

    /**
     * Drains, aborts, interrupts and joins; it never throws. An interrupt of the calling thread ends the drain early
     * and is put back when this returns. No new command is accepted by the time this is called.
     *
     * @param queues the queues, as they are when asked
     * @param drain how long to let the queues drain
     * @param nanoTime the source every budget runs on
     * @param abandoned told each resource whose worker did not stop in time
     */
    static void stop(Supplier<List<ResourceQueue>> queues, Duration drain, LongSupplier nanoTime,
                     Consumer<ResourceId> abandoned) {
        boolean interrupted = false;
        try {
            drain(queues.get(), Deadline.after(nanoTime, drain));
            interrupted = Thread.interrupted();
            List<ResourceQueue> all = queues.get();
            Deadline abortBy = Deadline.after(nanoTime, CommandQueues.ABORT_BUDGET);
            eachQueue(all, queue -> queue.abort(abortBy), "abort");
            eachQueue(all, ResourceQueue::interruptWorker, "interrupt the worker of");
            join(all, Deadline.after(nanoTime, CommandQueues.JOIN_BUDGET), abandoned);
        } catch (RuntimeException e) {
            LOG.error("Queue shutdown failed", e);
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** One queue failing must not stop the others from being shut down. */
    private static void eachQueue(List<ResourceQueue> all, Consumer<ResourceQueue> action, String what) {
        for (ResourceQueue queue : all) {
            try {
                action.accept(queue);
            } catch (RuntimeException e) {
                LOG.error("Queue shutdown failed: could not {} {}", what, queue.id().identity(), e);
            }
        }
    }

    private static void drain(List<ResourceQueue> all, Deadline deadline) {
        try {
            for (ResourceQueue queue : all) {
                if (!drained(queue, deadline)) {
                    return;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("Interrupted while draining the queues");
        }
    }

    /** Waits in short slices, so the deadline is re-read from the time source each time. */
    private static boolean drained(ResourceQueue queue, Deadline deadline) throws InterruptedException {
        while (true) {
            long remaining = deadline.remainingNanos();
            if (remaining <= 0) {
                return false;
            }
            if (queue.awaitIdle(Math.min(remaining, DRAIN_SLICE_NANOS))) {
                return true;
            }
        }
    }

    /**
     * Joins the workers before the deadline, through any interrupt, and restores the interrupt flag at the end. A
     * join goes round in slices of {@value #JOIN_SLICE_NANOS} ns of real time and reads the deadline's ticker
     * between them, so what ends it is that ticker.
     */
    private static void join(List<ResourceQueue> all, Deadline deadline, Consumer<ResourceId> abandoned) {
        boolean interrupted = false;
        try {
            for (ResourceQueue queue : all) {
                Thread worker = queue.workerThread();
                long remaining = deadline.remainingNanos();
                while (worker != null && worker.isAlive() && remaining > 0) {
                    try {
                        worker.join(Duration.ofNanos(Math.min(remaining, JOIN_SLICE_NANOS)));
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                    remaining = deadline.remainingNanos();
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        for (ResourceQueue queue : all) {
            Thread worker = queue.workerThread();
            if (worker != null && worker.isAlive()) {
                LOG.warn("The worker for {} did not stop within the shutdown budget and is abandoned",
                    queue.id().identity());
                abandoned.accept(queue.id());
            }
        }
    }
}
