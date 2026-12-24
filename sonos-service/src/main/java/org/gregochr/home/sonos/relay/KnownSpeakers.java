package org.gregochr.home.sonos.relay;

import java.net.InetAddress;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * Admits every address that has been a speaker's in any household of this run (docs/STEP-11.md section 4): a speaker
 * that comes back may connect before any topology names it again. At most {@link #REMEMBERED_MOST} are remembered,
 * the one seen longest ago forgotten first and never one of the current household's. An address not yet seen may be
 * waited for.
 */
public final class KnownSpeakers implements Admission {

    /** The most addresses remembered. */
    static final int REMEMBERED_MOST = 64;

    private final Supplier<Set<InetAddress>> current;
    private final Runnable look;
    private final Waiter waiter;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition told = lock.newCondition();
    /** In the order last seen, the longest ago first. */
    private final LinkedHashSet<InetAddress> seen = new LinkedHashSet<>();

    /**
     * Creates the memory, empty.
     *
     * @param current the addresses of the current household's speakers; it must not block
     * @param look asks for a fresh read of the household; it must not block
     * @param waiter how a wait is made
     */
    public KnownSpeakers(Supplier<Set<InetAddress>> current, Runnable look, Waiter waiter) {
        this.current = Objects.requireNonNull(current, "current");
        this.look = Objects.requireNonNull(look, "look");
        this.waiter = Objects.requireNonNull(waiter, "waiter");
    }

    /**
     * A household was published: its speakers are remembered and whoever waits is woken.
     *
     * @param speakers the addresses of its speakers
     */
    public void household(Collection<InetAddress> speakers) {
        lock.lock();
        try {
            for (InetAddress address : speakers) {
                seen.remove(address);
                seen.add(address);
            }
            for (Iterator<InetAddress> oldest = seen.iterator(); oldest.hasNext()
                    && seen.size() > REMEMBERED_MOST;) {
                if (!speakers.contains(oldest.next())) {
                    oldest.remove();
                }
            }
            told.signalAll();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean now(InetAddress address) {
        if (current.get().contains(address)) {
            return true;
        }
        lock.lock();
        try {
            return seen.contains(address);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean soon(InetAddress address, Deadline deadline) throws InterruptedException {
        look.run();
        lock.lockInterruptibly();
        try {
            while (!now(address) && !deadline.hasPassed()) {
                waiter.awaitUntil(told, deadline);
            }
            return now(address);
        } finally {
            lock.unlock();
        }
    }
}
