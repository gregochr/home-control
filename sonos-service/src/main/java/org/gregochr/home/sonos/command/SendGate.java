package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/** The gate that shutdown closes before any more relay addresses are sent (docs/STEP-11.md 3.5). */
final class SendGate {

    /** Read while a relay address is sent; written once, by shutdown, to wait for the sends under way. */
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private volatile boolean closed;

    boolean closed() {
        return closed;
    }

    void close(Duration patience) throws InterruptedException {
        closed = true;
        if (lock.writeLock().tryLock(patience.toNanos(), TimeUnit.NANOSECONDS)) {
            lock.writeLock().unlock();
        }
    }

    <T> T send(Supplier<T> open, Supplier<T> otherwise) {
        lock.readLock().lock();
        try {
            return closed ? otherwise.get() : open.get();
        } finally {
            lock.readLock().unlock();
        }
    }
}
