package org.gregochr.home.sonos.command;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import org.gregochr.home.sonos.device.LinkThreads;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.StateLock;

/**
 * The household's locks and the rules that keep them from deadlocking (docs/STEP-4.md, "The lock layer").
 *
 * <p>There are three kinds. <strong>T</strong>, the topology lock, is one fair read-write lock: a group change
 * takes it for writing, every command that acts on a coordinator for reading. <strong>C(p)</strong> is a fair lock
 * per coordinator, held for a whole transport sequence. <strong>V(p)</strong> is another per coordinator, held for
 * every volume write. A fourth, the room assembler's lock, is taken through {@link #stateLock()} so it is part of
 * the same order.
 *
 * <p>The locks are always taken in one order: T (level 1), then one C or one V (level 2), then the assembler's lock
 * (level 3), then the platform's own (levels 4 and 5, which it takes itself). The class keeps, per thread, a record
 * of what the thread holds and throws {@link IllegalStateException} for any request that breaks the order, so a bug
 * fails a test instead of deadlocking one day:
 * <ol>
 *   <li>T is never requested while holding any other lock, T included;
 *   <li>a read hold is never upgraded to write;
 *   <li>write to read is a {@linkplain #downgrade downgrade}, which never blocks;
 *   <li>never two of C and V together, never two Cs, never two Vs;
 *   <li>a lock of a lower level is never requested while holding one of a higher level;
 *   <li>every T, C and V wait is timed and fair ({@code tryLock(timeout)}, never the barging {@code tryLock()});
 *       a lock taken under T write is always free and uses {@code tryLock(0)}, and failing it is a bug;
 *   <li>an interrupted wait rethrows, leaves nothing held, and every hold is released in a {@code finally}.
 * </ol>
 * Link threads (rule 8) may not take T, C or V at all: they are marked by {@link LinkThreads}.
 */
public final class HouseholdLocks {

    /** The wait for a lock ran out. The command fails with {@code device-timeout} and {@code reason: lock-wait}. */
    public static final class LockWaitException extends Exception {

        private static final long serialVersionUID = 1L;

        LockWaitException(String lock) {
            super("Timed out waiting for the " + lock + " lock");
        }
    }

    /** A lock that is held; closing it releases the lock. Closing twice does nothing. */
    public static final class Hold implements AutoCloseable {

        private final Runnable release;
        private boolean closed;

        private Hold(Runnable release) {
            this.release = release;
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                release.run();
            }
        }

        private void disown() {
            closed = true;
        }
    }

    private enum Mode { READ, WRITE }

    /** What one thread holds. */
    private static final class Held {
        private Mode topology;
        private PlayerId coordinator;
        private PlayerId volume;
        private boolean state;

        private boolean nothing() {
            return topology == null && coordinator == null && volume == null && !state;
        }
    }

    private final Clock clock;
    private final ReentrantReadWriteLock topology = new ReentrantReadWriteLock(true);
    private final Map<PlayerId, ReentrantLock> coordinators = new ConcurrentHashMap<>();
    private final Map<PlayerId, ReentrantLock> volumes = new ConcurrentHashMap<>();
    private final ReentrantLock state = new ReentrantLock();
    private final ThreadLocal<Held> holds = new ThreadLocal<>();

    /**
     * Creates the locks.
     *
     * @param clock the clock every deadline is measured on
     */
    public HouseholdLocks(Clock clock) {
        this.clock = clock;
    }

    /**
     * Takes T for reading.
     *
     * @param deadline when to stop waiting
     * @return the hold
     * @throws LockWaitException if the deadline passed first
     * @throws InterruptedException if interrupted while waiting
     */
    public Hold readTopology(Instant deadline) throws LockWaitException, InterruptedException {
        return takeTopology(Mode.READ, deadline);
    }

    /**
     * Takes T for writing.
     *
     * @param deadline when to stop waiting
     * @return the hold
     * @throws LockWaitException if the deadline passed first
     * @throws InterruptedException if interrupted while waiting
     */
    public Hold writeTopology(Instant deadline) throws LockWaitException, InterruptedException {
        return takeTopology(Mode.WRITE, deadline);
    }

    private Hold takeTopology(Mode mode, Instant deadline) throws LockWaitException, InterruptedException {
        Held held = begin("T");
        try {
            if (held.topology == Mode.READ && mode == Mode.WRITE) {
                throw new IllegalStateException("T cannot be upgraded from read to write");
            }
            if (!held.nothing()) {
                throw new IllegalStateException("T must be requested first, while holding no lock");
            }
            Lock lock = mode == Mode.READ ? topology.readLock() : topology.writeLock();
            acquire(lock, deadline, false, "topology");
            held.topology = mode;
        } finally {
            tidy(held);
        }
        return new Hold(() -> {
            if (mode == Mode.READ) {
                topology.readLock().unlock();
            } else {
                topology.writeLock().unlock();
            }
            held.topology = null;
            tidy(held);
        });
    }

    /**
     * Changes a write hold on T into a read hold without ever letting another writer in. A coordinator lock taken
     * under the write hold stays held.
     *
     * @param write the write hold; it is consumed
     * @return the read hold
     */
    public Hold downgrade(Hold write) {
        Held held = holds.get();
        if (held == null || held.topology != Mode.WRITE) {
            throw new IllegalStateException("Only a write hold on T can be downgraded");
        }
        topology.readLock().lock();
        topology.writeLock().unlock();
        held.topology = Mode.READ;
        write.disown();
        return new Hold(() -> {
            topology.readLock().unlock();
            held.topology = null;
            tidy(held);
        });
    }

    /**
     * Takes the coordinator lock of a player, for a whole transport sequence.
     *
     * @param player the coordinator
     * @param deadline when to stop waiting (ignored under T write, where the lock is always free)
     * @return the hold
     * @throws LockWaitException if the deadline passed first
     * @throws InterruptedException if interrupted while waiting
     */
    public Hold coordinator(PlayerId player, Instant deadline) throws LockWaitException, InterruptedException {
        Held held = begin("C");
        ReentrantLock lock = coordinators.computeIfAbsent(player, key -> new ReentrantLock(true));
        try {
            levelTwo(held, "C");
            acquire(lock, deadline, held.topology == Mode.WRITE, "coordinator");
            held.coordinator = player;
        } finally {
            tidy(held);
        }
        return new Hold(() -> {
            lock.unlock();
            held.coordinator = null;
            tidy(held);
        });
    }

    /**
     * Takes the volume lock of a player, for every volume write of its group.
     *
     * @param player the group's coordinator
     * @param deadline when to stop waiting (ignored under T write, where the lock is always free)
     * @return the hold
     * @throws LockWaitException if the deadline passed first
     * @throws InterruptedException if interrupted while waiting
     */
    public Hold volume(PlayerId player, Instant deadline) throws LockWaitException, InterruptedException {
        Held held = begin("V");
        ReentrantLock lock = volumes.computeIfAbsent(player, key -> new ReentrantLock(true));
        try {
            levelTwo(held, "V");
            acquire(lock, deadline, held.topology == Mode.WRITE, "volume");
            held.volume = player;
        } finally {
            tidy(held);
        }
        return new Hold(() -> {
            lock.unlock();
            held.volume = null;
            tidy(held);
        });
    }

    /**
     * The room assembler's lock, level 3. Unlike T, C and V it may be taken on a link thread, which is where the
     * assembler runs. It may be taken while holding T, C or V, and not while holding itself.
     *
     * @return the lock
     */
    public StateLock stateLock() {
        return action -> {
            Held held = holds.get() == null ? fresh() : holds.get();
            try {
                if (held.state) {
                    throw new IllegalStateException("The state lock is not reentrant");
                }
                state.lock();
                held.state = true;
            } finally {
                tidy(held);
            }
            try {
                action.run();
            } finally {
                state.unlock();
                held.state = false;
                tidy(held);
            }
        };
    }

    /**
     * Tells whether the calling thread holds none of these locks. For tests.
     *
     * @return true when its record is empty
     */
    public boolean holdsNothing() {
        Held held = holds.get();
        return held == null || held.nothing();
    }

    /**
     * Tells whether a thread is queued for T. For tests, which wait on it instead of sleeping.
     *
     * @param thread the thread
     * @return true if it is parked waiting for T
     */
    public boolean topologyHasQueuedThread(Thread thread) {
        return topology.hasQueuedThread(thread);
    }

    /**
     * How many threads are queued for T. For tests.
     *
     * @return the number
     */
    public int topologyQueueLength() {
        return topology.getQueueLength();
    }

    /**
     * Tells whether a thread is queued for a player's coordinator lock. For tests.
     *
     * @param player the coordinator
     * @param thread the thread
     * @return true if it is parked waiting for the lock
     */
    public boolean coordinatorHasQueuedThread(PlayerId player, Thread thread) {
        ReentrantLock lock = coordinators.get(player);
        return lock != null && lock.hasQueuedThread(thread);
    }

    /**
     * How many threads are queued for a player's coordinator lock. For tests.
     *
     * @param player the coordinator
     * @return the number
     */
    public int coordinatorQueueLength(PlayerId player) {
        ReentrantLock lock = coordinators.get(player);
        return lock == null ? 0 : lock.getQueueLength();
    }

    /**
     * Tells whether a thread is queued for a player's volume lock. For tests.
     *
     * @param player the coordinator
     * @param thread the thread
     * @return true if it is parked waiting for the lock
     */
    public boolean volumeHasQueuedThread(PlayerId player, Thread thread) {
        ReentrantLock lock = volumes.get(player);
        return lock != null && lock.hasQueuedThread(thread);
    }

    /**
     * How many threads are queued for a player's volume lock. For tests.
     *
     * @param player the coordinator
     * @return the number
     */
    public int volumeQueueLength(PlayerId player) {
        ReentrantLock lock = volumes.get(player);
        return lock == null ? 0 : lock.getQueueLength();
    }

    private Held begin(String lock) {
        if (LinkThreads.isLinkThread()) {
            throw new IllegalStateException("A link thread must not take " + lock
                + ": link work holds no device lock");
        }
        Held held = holds.get();
        return held == null ? fresh() : held;
    }

    private Held fresh() {
        Held held = new Held();
        holds.set(held);
        return held;
    }

    private void tidy(Held held) {
        if (held.nothing() && holds.get() == held) {
            holds.remove();
        }
    }

    private static void levelTwo(Held held, String lock) {
        if (held.state) {
            throw new IllegalStateException(lock + " cannot be taken while holding the state lock (level 3)");
        }
        if (held.coordinator != null || held.volume != null) {
            throw new IllegalStateException(lock + " cannot be taken while holding a coordinator or volume lock");
        }
    }

    private void acquire(Lock lock, Instant deadline, boolean underWrite, String name)
        throws LockWaitException, InterruptedException {
        if (underWrite) {
            if (!lock.tryLock(0, TimeUnit.NANOSECONDS)) {
                throw new IllegalStateException("The " + name + " lock was not free under T write");
            }
            return;
        }
        long nanos = Math.max(0L, Duration.between(clock.instant(), deadline).toNanos());
        if (!lock.tryLock(nanos, TimeUnit.NANOSECONDS)) {
            throw new LockWaitException(name);
        }
    }
}
