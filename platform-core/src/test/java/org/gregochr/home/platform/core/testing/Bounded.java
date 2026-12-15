package org.gregochr.home.platform.core.testing;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Waits for a future or a thread that another thread finishes, for a bounded time, so that a test which would
 * otherwise hang forever fails (or times out under mutation testing) in seconds. A passing test waits only as long as
 * the other thread takes; the limit is {@link TestPatience#PATIENCE} unless the caller names another.
 */
public final class Bounded {

    private Bounded() {
    }

    /**
     * Returns the future's value, or fails the test once {@link TestPatience#PATIENCE} has passed.
     *
     * @param future the future another thread completes
     * @param <T> the value type
     * @return the value
     */
    public static <T> T result(CompletableFuture<T> future) {
        return result(future, TestPatience.PATIENCE);
    }

    /**
     * Returns the future's value, or fails the test once the patience has passed.
     *
     * @param future the future another thread completes
     * @param patience how long to wait before failing
     * @param <T> the value type
     * @return the value
     */
    public static <T> T result(CompletableFuture<T> future, Duration patience) {
        return future.orTimeout(patience.toNanos(), TimeUnit.NANOSECONDS).join();
    }

    /**
     * Waits for the thread to end, or fails the test once {@link TestPatience#PATIENCE} has passed.
     *
     * @param thread the thread another part of the test ends
     */
    public static void join(Thread thread) {
        join(thread, TestPatience.PATIENCE);
    }

    /**
     * Waits for the thread to end, or fails the test once the patience has passed.
     *
     * @param thread the thread another part of the test ends
     * @param patience how long to wait before failing
     */
    public static void join(Thread thread, Duration patience) {
        try {
            thread.join(patience.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while waiting for thread " + thread.getName(), e);
        }
        if (thread.isAlive()) {
            throw new AssertionError("Thread " + thread.getName() + " still running after " + patience);
        }
    }
}
