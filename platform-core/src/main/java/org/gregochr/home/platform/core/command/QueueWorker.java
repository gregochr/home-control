package org.gregochr.home.platform.core.command;

import java.util.concurrent.locks.LockSupport;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The worker loop of one resource queue: run the next command, or wait for one, until the queue is closed.
 */
final class QueueWorker implements Runnable {

    private static final Logger LOG = LoggerFactory.getLogger(QueueWorker.class);
    private static final long BACKOFF_NANOS = 50_000_000L;

    private final ResourceQueue queue;

    QueueWorker(ResourceQueue queue) {
        this.queue = queue;
    }

    @Override
    public void run() {
        while (!queue.isClosed()) {
            try {
                if (!queue.runNext()) {
                    waitForWork();
                }
            } catch (RuntimeException | Error e) {
                LOG.error("The worker for {} hit an unexpected failure and carries on", queue.id().identity(), e);
                LockSupport.parkNanos(BACKOFF_NANOS);
            }
        }
    }

    private void waitForWork() {
        try {
            queue.awaitWork();
        } catch (InterruptedException e) {
            // Only shutdown interrupts a worker, and the loop condition re-checks whether the queue is closed.
            return;
        }
    }
}
