package org.gregochr.home.platform.core.command;

/**
 * The worker loop of one resource queue: run the next command, or wait for one, until the queue is closed.
 */
final class QueueWorker implements Runnable {

    private final ResourceQueue queue;

    QueueWorker(ResourceQueue queue) {
        this.queue = queue;
    }

    @Override
    public void run() {
        while (!queue.isClosed()) {
            if (!queue.runNext()) {
                waitForWork();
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
