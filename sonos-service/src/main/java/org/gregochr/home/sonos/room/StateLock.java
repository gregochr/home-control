package org.gregochr.home.sonos.room;

import java.util.concurrent.locks.ReentrantLock;

/**
 * The room assembler's lock. In the running service it is taken through the command layer's {@code HouseholdLocks},
 * which records it as level 4 of the lock order; {@link #plain()} is the same lock without that record.
 */
@FunctionalInterface
public interface StateLock {

    /**
     * Runs an action while holding the lock. The action must do no device I/O.
     *
     * @param action what to run
     */
    void run(Runnable action);

    /**
     * A lock with no record of who holds it.
     *
     * @return the lock
     */
    static StateLock plain() {
        ReentrantLock lock = new ReentrantLock();
        return action -> {
            lock.lock();
            try {
                action.run();
            } finally {
                lock.unlock();
            }
        };
    }
}
