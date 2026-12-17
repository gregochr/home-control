package org.gregochr.home.platform.core.command;

import java.util.concurrent.CountDownLatch;

import org.gregochr.home.platform.core.ResourceId;

/**
 * Holds a resource queue's lock from another thread, so a test in another module can make the runner find it busy
 * at an exact moment (it ships in the test-fixtures jar).
 */
public final class QueueLocks {

    private QueueLocks() {
    }

    /** A held lock; closing it lets go. */
    public static final class Held implements AutoCloseable {

        private final CountDownLatch release;
        private final Thread holder;

        private Held(CountDownLatch release, Thread holder) {
            this.release = release;
            this.holder = holder;
        }

        @Override
        public void close() throws InterruptedException {
            release.countDown();
            holder.join();
        }
    }

    /**
     * Takes the lock of a resource's queue on a thread of its own and returns once it is held.
     *
     * @param queues the queues
     * @param resource the resource, which must be registered
     * @return the held lock, to close
     * @throws InterruptedException if interrupted while the thread takes the lock
     */
    public static Held hold(CommandQueues queues, ResourceId resource) throws InterruptedException {
        ResourceQueue queue = queues.requireQueue(resource);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = Thread.ofPlatform().daemon().name("queue-lock-holder").unstarted(() -> {
            queue.lock.lock();
            try {
                held.countDown();
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                queue.lock.unlock();
            }
        });
        Held result = new Held(release, holder);
        holder.start();
        held.await();
        return result;
    }
}
