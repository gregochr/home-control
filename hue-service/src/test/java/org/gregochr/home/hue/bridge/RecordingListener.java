package org.gregochr.home.hue.bridge;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;

/**
 * A {@link BridgeStatusListener} that records what it is told, in order, as {@code online:true}, {@code tls:false}
 * and {@code cache}, and lets a test wait, in real time, for what it expects.
 */
final class RecordingListener implements BridgeStatusListener {

    private static final Duration PATIENCE = Duration.ofSeconds(20);

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final List<String> log = new ArrayList<>();
    private final List<CacheView> views = new ArrayList<>();
    private final AtomicReference<RuntimeException> failNext = new AtomicReference<>();
    private final AtomicReference<CountDownLatch[]> blockNext = new AtomicReference<>();

    @Override
    public void online(boolean online) {
        add("online:" + online);
    }

    @Override
    public void tlsFailed(boolean failed) {
        add("tls:" + failed);
    }

    @Override
    public void cacheChanged(CacheView view) {
        RuntimeException failure = failNext.getAndSet(null);
        if (failure != null) {
            throw failure;
        }
        CountDownLatch[] block = blockNext.getAndSet(null);
        if (block != null) {
            block[0].countDown();
            awaitWithoutGivingUp(block[1]);
        }
        lock.lock();
        try {
            views.add(view);
        } finally {
            lock.unlock();
        }
        add("cache");
    }

    /** Makes the next {@code cacheChanged} throw, as a listener with a bug would, and record nothing. */
    void failNextCacheChange(RuntimeException failure) {
        failNext.set(failure);
    }

    /**
     * Makes the next {@code cacheChanged} signal {@code entered} and then wait, whatever interrupts it, until
     * {@code leave} is counted down: a listener that cannot be stopped.
     */
    void blockNextCacheChange(CountDownLatch entered, CountDownLatch leave) {
        blockNext.set(new CountDownLatch[] {entered, leave});
    }

    private static void awaitWithoutGivingUp(CountDownLatch latch) {
        boolean again = true;
        while (again) {
            try {
                latch.await();
                again = false;
            } catch (InterruptedException e) {
                again = true;
            }
        }
    }

    private void add(String entry) {
        lock.lock();
        try {
            log.add(entry);
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    List<String> log() {
        lock.lock();
        try {
            return List.copyOf(log);
        } finally {
            lock.unlock();
        }
    }

    CacheView lastView() {
        lock.lock();
        try {
            return views.get(views.size() - 1);
        } finally {
            lock.unlock();
        }
    }

    /** Waits until the log has {@code count} entries equal to {@code entry}. */
    void awaitCount(String entry, int count) throws InterruptedException {
        await(entries -> entries.stream().filter(entry::equals).count() >= count, count + " x " + entry);
    }

    /** Waits until the log holds at least {@code size} entries in all. */
    void awaitSize(int size) throws InterruptedException {
        await(entries -> entries.size() >= size, size + " entries");
    }

    private void await(Predicate<List<String>> ready, String what) throws InterruptedException {
        long nanos = PATIENCE.toNanos();
        lock.lock();
        try {
            while (!ready.test(log)) {
                if (nanos <= 0) {
                    throw new AssertionError("Timed out waiting for " + what + "; the log is " + log);
                }
                nanos = changed.awaitNanos(nanos);
            }
        } finally {
            lock.unlock();
        }
    }
}
