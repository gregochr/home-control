package org.gregochr.home.sonos.art;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.sonos.device.ArtSourceKey;

/**
 * How many fetches may be running for one source at a time: one per speaker, one per outside host (ADR-0030,
 * ADR-0032). The map drops an entry when its last permit returns, so names an attacker chooses cannot make it grow.
 * {@link #tryAcquire(ArtSourceKey)} never waits; {@link #tryAcquire(ArtSourceKey, long)} waits for a permit to come
 * back.
 */
final class SourceSlots {

    private final int perSource;
    private final Map<ArtSourceKey, Integer> held = new HashMap<>();
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition returned = lock.newCondition();

    /**
     * Creates the slots.
     *
     * @param perSource how many permits one source has
     * @throws IllegalArgumentException if it is below 1
     */
    SourceSlots(int perSource) {
        if (perSource < 1) {
            throw new IllegalArgumentException("perSource must be positive");
        }
        this.perSource = perSource;
    }

    /**
     * Takes a permit of a source if it has one free.
     *
     * @param key the source
     * @return true if taken; the caller must {@link #release} it
     */
    boolean tryAcquire(ArtSourceKey key) {
        Objects.requireNonNull(key, "key");
        lock.lock();
        try {
            return take(key);
        } finally {
            lock.unlock();
        }
    }

    private boolean take(ArtSourceKey key) {
        int current = held.getOrDefault(key, 0);
        if (current >= perSource) {
            return false;
        }
        held.put(key, current + 1);
        return true;
    }

    /**
     * Takes a permit of a source, waiting up to a time for one to come back.
     *
     * @param key the source
     * @param maxWaitNanos how long to wait at most, in nanoseconds; 0 or less does not wait
     * @return true if taken; the caller must {@link #release} it
     * @throws InterruptedException if the thread is interrupted while it waits
     */
    boolean tryAcquire(ArtSourceKey key, long maxWaitNanos) throws InterruptedException {
        Objects.requireNonNull(key, "key");
        long left = maxWaitNanos;
        lock.lockInterruptibly();
        try {
            while (!take(key)) {
                if (left <= 0) {
                    return false;
                }
                left = returned.awaitNanos(left);
            }
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns a permit.
     *
     * @param key the source
     * @throws IllegalStateException if the source holds none
     */
    void release(ArtSourceKey key) {
        lock.lock();
        try {
            Integer current = held.get(key);
            if (current == null) {
                throw new IllegalStateException("No permit held for this source");
            }
            if (current == 1) {
                held.remove(key);
            } else {
                held.put(key, current - 1);
            }
            returned.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /**
     * How many sources hold a permit now.
     *
     * @return the number of entries, 0 when every permit is back
     */
    int sources() {
        lock.lock();
        try {
            return held.size();
        } finally {
            lock.unlock();
        }
    }
}
