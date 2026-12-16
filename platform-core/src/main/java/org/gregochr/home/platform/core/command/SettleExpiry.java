package org.gregochr.home.platform.core.command;

import java.util.function.BiConsumer;

import org.gregochr.home.platform.core.ResourceId;

/**
 * Runs a settling value's expiry for one queue. It is called on the shared scheduler, which must never wait for a
 * queue lock: it takes the lock only if that is free, and otherwise hands the expiry to its own virtual thread, which
 * may wait. At most one exists per settling family, it holds no carrier thread while parked.
 */
final class SettleExpiry {

    private final ResourceId id;
    private final TrackedLock lock;
    private final BiConsumer<CommandFamily, DesiredTracker.Entry> expireLocked;

    /**
     * Creates the expiry.
     *
     * @param id the queue's resource
     * @param lock the queue's lock
     * @param expireLocked what to do with the lock held: drop the entry if it is still the current one
     */
    SettleExpiry(ResourceId id, TrackedLock lock, BiConsumer<CommandFamily, DesiredTracker.Entry> expireLocked) {
        this.id = id;
        this.lock = lock;
        this.expireLocked = expireLocked;
    }

    void expired(CommandFamily family, DesiredTracker.Entry entry) {
        if (lock.tryLock()) {
            try {
                expireLocked.accept(family, entry);
            } finally {
                lock.unlock();
            }
        } else {
            Thread.ofVirtual().name("settle-expiry-" + id.identity()).start(() -> {
                lock.lock();
                try {
                    expireLocked.accept(family, entry);
                } finally {
                    lock.unlock();
                }
            });
        }
    }
}
