package org.gregochr.home.sonos.command;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.LinkThreads;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.StateLock;

/**
 * The household's locks and the rules that keep them from deadlocking (docs/STEP-4.md, "The lock layer").
 *
 * <p>There are three kinds. <strong>T</strong>, the topology lock, is one fair read-write lock: a group change
 * takes it for writing, every command that acts on a coordinator for reading. <strong>C(p)</strong> is a fair lock
 * per coordinator, held for a whole transport sequence. <strong>V(p)</strong> is another per coordinator, held for
 * every volume write. <strong>W(p)</strong> is a fair lock per player, held around one room's stale check, device
 * volume write and record. A last one, the room assembler's lock, is taken through {@link #stateLock()} so it is
 * part of the same order.
 *
 * <p>A lock is never handed out: the code that needs it is a {@link Body} passed to {@code underTopologyRead},
 * {@code underTopologyWrite}, {@code underCoordinator}, {@code underVolume} or {@code underVolumeWrite}, which takes
 * the lock, runs the body and releases the lock in a {@code finally}, so a lock cannot outlive the call that took
 * it. Nesting the calls is how more than one lock is held:
 * {@code underTopologyRead(d, () -> underVolume(p, d, body))}.
 *
 * <p>The locks are always taken in one order: T (level 1), then one C or one V (level 2), then one W (level 3), then
 * the assembler's lock (level 4), then the platform's own (levels 5 and 6, which it takes itself). W is requested
 * only while holding T, never twice, and never on a link thread; nothing takes V or C while holding W. The class
 * keeps, per thread, a record of what the thread holds and throws {@link IllegalStateException} for any request that
 * breaks the order, so a bug fails a test instead of deadlocking one day:
 * <ol>
 *   <li>T is never requested while holding any other lock, T included;
 *   <li>a read hold is never upgraded to write;
 *   <li>write to read is a downgrade ({@link #writeThenRead}), which never blocks;
 *   <li>never two of C and V together, never two Cs, never two Vs, never two Ws, and W only under T;
 *   <li>a lock of a lower level is never requested while holding one of a higher level;
 *   <li>every T, C, V and W wait is timed and fair ({@code tryLock(timeout)}, never the barging {@code tryLock()});
 *       a lock taken under T write is always free and uses {@code tryLock(0)}, and failing it is a bug;
 *   <li>an interrupted wait rethrows, leaves nothing held, and every hold is released in a {@code finally}.
 * </ol>
 * Every wait is timed on the monotonic ticker its {@link Deadline} carries, so a step of the wall clock neither
 * shortens nor lengthens one. Link threads (rule 8) may not take T, C or V at all: they are marked by
 * {@link LinkThreads}.
 */
public final class HouseholdLocks {

    /** The wait for a lock ran out. The command fails with {@code device-timeout} and {@code reason: lock-wait}. */
    public static final class LockWaitException extends Exception {

        private static final long serialVersionUID = 1L;

        LockWaitException(String lock) {
            super("Timed out waiting for the " + lock + " lock");
        }
    }

    /**
     * What runs while locks are held. It may take the next lock in the order, and so may throw what the locks throw.
     *
     * @param <R> what it returns
     */
    @FunctionalInterface
    public interface Body<R> {

        /**
         * Runs the body.
         *
         * @return its result
         * @throws LockWaitException if a lock it takes is not free in time
         * @throws InterruptedException if interrupted while waiting
         */
        R run() throws LockWaitException, InterruptedException;
    }

    /** The part of {@link #writeThenRead} that runs under T for writing. */
    @FunctionalInterface
    public interface WriteStep {

        /**
         * Runs the write part.
         *
         * @return the coordinator whose lock is taken, still under the write, and held through the read part
         * @throws LockWaitException if a lock it takes is not free in time
         * @throws InterruptedException if interrupted while waiting
         */
        PlayerId run() throws LockWaitException, InterruptedException;
    }

    private enum Mode { READ, WRITE }

    /** What one thread holds. */
    private static final class Held {
        private Mode topology;
        private PlayerId coordinator;
        private PlayerId volume;
        private PlayerId volumeWrite;
        private boolean state;

        private boolean nothing() {
            return topology == null && coordinator == null && volume == null && volumeWrite == null && !state;
        }
    }

    private final ReentrantReadWriteLock topology = new ReentrantReadWriteLock(true);
    private final Map<PlayerId, ReentrantLock> coordinators = new ConcurrentHashMap<>();
    private final Map<PlayerId, ReentrantLock> volumes = new ConcurrentHashMap<>();
    private final Map<PlayerId, ReentrantLock> volumeWrites = new ConcurrentHashMap<>();
    private final ReentrantLock state = new ReentrantLock();
    private final ThreadLocal<Held> holds = new ThreadLocal<>();
    private volatile Runnable betweenReleases = () -> { };
    private volatile LongConsumer waited = nanos -> { };

    /**
     * Runs a body holding T for reading.
     *
     * @param deadline when to stop waiting for T
     * @param body what to run
     * @param <R> what the body returns
     * @return the body's result
     * @throws LockWaitException if the deadline passed first, or a lock the body takes timed out
     * @throws InterruptedException if interrupted while waiting
     */
    public <R> R underTopologyRead(Deadline deadline, Body<R> body) throws LockWaitException, InterruptedException {
        return underTopology(Mode.READ, deadline, body);
    }

    /**
     * Runs a body holding T for writing.
     *
     * @param deadline when to stop waiting for T
     * @param body what to run
     * @param <R> what the body returns
     * @return the body's result
     * @throws LockWaitException if the deadline passed first
     * @throws InterruptedException if interrupted while waiting
     */
    public <R> R underTopologyWrite(Deadline deadline, Body<R> body) throws LockWaitException, InterruptedException {
        return underTopology(Mode.WRITE, deadline, body);
    }

    private <R> R underTopology(Mode mode, Deadline deadline, Body<R> body) throws LockWaitException,
        InterruptedException {
        Held held = begin("T");
        checkTopologyFree(held, mode);
        Lock lock = mode == Mode.READ ? topology.readLock() : topology.writeLock();
        return locked(lock, held, deadline, false, "topology", on -> held.topology = on ? mode : null, body);
    }

    private void checkTopologyFree(Held held, Mode mode) {
        try {
            if (held.topology == Mode.READ && mode == Mode.WRITE) {
                throw new IllegalStateException("T cannot be upgraded from read to write");
            }
            if (!held.nothing()) {
                throw new IllegalStateException("T must be requested first, while holding no lock");
            }
        } catch (IllegalStateException e) {
            tidy(held);
            throw e;
        }
    }

    private void checkLevelTwo(Held held, String lock) {
        try {
            levelTwo(held, lock);
        } catch (IllegalStateException e) {
            tidy(held);
            throw e;
        }
    }

    /**
     * Runs a body holding T for writing, then without ever letting another writer in changes the hold into a read
     * hold and runs a second body. The write part names a coordinator, whose lock is taken under the write (it is
     * always free there) and stays held through the read part. Both holds are released when the call ends.
     *
     * @param deadline when to stop waiting for T
     * @param writePart runs under the write hold and returns the coordinator to lock
     * @param readPart runs under the read hold and the coordinator's lock
     * @param <R> what the read part returns
     * @return the read part's result
     * @throws LockWaitException if the deadline passed first
     * @throws InterruptedException if interrupted while waiting
     */
    public <R> R writeThenRead(Deadline deadline, WriteStep writePart, Body<R> readPart) throws LockWaitException,
        InterruptedException {
        Held held = begin("T");
        checkTopologyFree(held, Mode.WRITE);
        Lock write = topology.writeLock();
        Lock read = topology.readLock();
        boolean acquired = false;
        try {
            acquired = write.tryLock(untilDeadline(deadline), TimeUnit.NANOSECONDS);
        } finally {
            if (!acquired) {
                tidy(held);
            }
        }
        if (!acquired) {
            throw new LockWaitException("topology");
        }
        boolean writing = true;
        try {
            held.topology = Mode.WRITE;
            PlayerId player = Objects.requireNonNull(writePart.run(), "coordinator");
            levelTwo(held, "C");
            ReentrantLock coordinator = coordinators.computeIfAbsent(player, key -> new ReentrantLock(true));
            if (!coordinator.tryLock(0L, TimeUnit.NANOSECONDS)) {
                throw new IllegalStateException("The coordinator lock was not free under T write");
            }
            held.coordinator = player;
            read.lock();
            write.unlock();
            writing = false;
            held.topology = Mode.READ;
            try {
                return readPart.run();
            } finally {
                releaseCoordinatorThenRead(coordinator, read, held);
            }
        } finally {
            if (held.coordinator != null) {
                coordinators.get(held.coordinator).unlock();
                held.coordinator = null;
            }
            if (writing) {
                write.unlock();
                held.topology = null;
            }
            tidy(held);
        }
    }

    /**
     * Releases C and then T read, in that order always: once T read is let go another thread can take T write, and
     * under T write every C and V must be free.
     */
    private void releaseCoordinatorThenRead(ReentrantLock coordinator, Lock read, Held held) {
        try {
            coordinator.unlock();
            held.coordinator = null;
            betweenReleases.run();
        } finally {
            read.unlock();
            held.topology = null;
        }
    }

    /**
     * Sets what runs in {@link #writeThenRead} after C is released and before T read is. For tests, which use it to
     * stand where a descheduled thread would, and see what another thread can then do.
     *
     * @param action what to run there
     */
    void betweenReleases(Runnable action) {
        this.betweenReleases = action;
    }

    /**
     * Runs a body holding the coordinator lock of a player, for a whole transport sequence.
     *
     * @param player the coordinator
     * @param deadline when to stop waiting (ignored under T write, where the lock is always free)
     * @param body what to run
     * @param <R> what the body returns
     * @return the body's result
     * @throws LockWaitException if the deadline passed first
     * @throws InterruptedException if interrupted while waiting
     */
    public <R> R underCoordinator(PlayerId player, Deadline deadline, Body<R> body) throws LockWaitException,
        InterruptedException {
        Held held = begin("C");
        ReentrantLock lock = coordinators.computeIfAbsent(player, key -> new ReentrantLock(true));
        checkLevelTwo(held, "C");
        return locked(lock, held, deadline, held.topology == Mode.WRITE, "coordinator",
            on -> held.coordinator = on ? player : null, body);
    }

    /**
     * Runs a body holding the volume lock of a player, for every volume write of its group.
     *
     * @param player the group's coordinator
     * @param deadline when to stop waiting (ignored under T write, where the lock is always free)
     * @param body what to run
     * @param <R> what the body returns
     * @return the body's result
     * @throws LockWaitException if the deadline passed first
     * @throws InterruptedException if interrupted while waiting
     */
    public <R> R underVolume(PlayerId player, Deadline deadline, Body<R> body) throws LockWaitException,
        InterruptedException {
        Held held = begin("V");
        ReentrantLock lock = volumes.computeIfAbsent(player, key -> new ReentrantLock(true));
        checkLevelTwo(held, "V");
        return locked(lock, held, deadline, held.topology == Mode.WRITE, "volume",
            on -> held.volume = on ? player : null, body);
    }

    /**
     * Runs a body holding the volume-write lock of a player, W(p): the check that no newer command wrote the room,
     * the device write and the record of it are one atomic step under it. It is level 3 (below C and V, above the
     * assembler's lock), requested only while holding T, never while holding another W, never on a link thread.
     * Nothing in a W body takes V or C or a queue lock, so with one W per thread there is no cycle. Under T write it
     * is always free ({@code tryLock(0)}) and failing it is a bug.
     *
     * @param player the room whose volume is written
     * @param deadline when to stop waiting (ignored under T write, where the lock is always free)
     * @param body what to run
     * @param <R> what the body returns
     * @return the body's result
     * @throws LockWaitException if the deadline passed first
     * @throws InterruptedException if interrupted while waiting
     */
    public <R> R underVolumeWrite(PlayerId player, Deadline deadline, Body<R> body) throws LockWaitException,
        InterruptedException {
        Held held = begin("W");
        ReentrantLock lock = volumeWrites.computeIfAbsent(player, key -> new ReentrantLock(true));
        checkVolumeWrite(held);
        return locked(lock, held, deadline, held.topology == Mode.WRITE, "volume-write",
            on -> held.volumeWrite = on ? player : null, body);
    }

    private void checkVolumeWrite(Held held) {
        String refusal = null;
        if (held.topology == null) {
            refusal = "W is taken only while holding T";
        } else if (held.volumeWrite != null) {
            refusal = "W cannot be taken while holding another W";
        } else if (held.state) {
            refusal = "W cannot be taken while holding the state lock (level 4)";
        }
        if (refusal != null) {
            tidy(held);
            throw new IllegalStateException(refusal);
        }
    }

    /**
     * The one place a T, C, V or W lock is taken and released: it waits for the lock (timed and fair, or at once when
     * the lock is free by construction under T write), runs the body, and releases the lock in a {@code finally}.
     */
    private <R> R locked(Lock lock, Held held, Deadline deadline, boolean free, String name,
                         Consumer<Boolean> mark, Body<R> body) throws LockWaitException, InterruptedException {
        boolean acquired = false;
        try {
            acquired = lock.tryLock(free ? 0L : untilDeadline(deadline), TimeUnit.NANOSECONDS);
        } finally {
            if (!acquired) {
                tidy(held);
            }
        }
        if (!acquired) {
            if (free) {
                throw new IllegalStateException("The " + name + " lock was not free under T write");
            }
            throw new LockWaitException(name);
        }
        try {
            mark.accept(Boolean.TRUE);
            return body.run();
        } finally {
            lock.unlock();
            mark.accept(Boolean.FALSE);
            tidy(held);
        }
    }

    /** The nanoseconds left on the deadline's own (monotonic) ticker, never negative: a lock wait is timed on it. */
    private long untilDeadline(Deadline deadline) {
        long nanos = Math.max(0L, deadline.remainingNanos());
        waited.accept(nanos);
        return nanos;
    }

    /** For tests: sees how long each timed lock wait is allowed to take, in nanoseconds. */
    void onWait(LongConsumer action) {
        this.waited = action;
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

    /** For tests: the lock queue state asked for by its name. */
    public boolean holdsNothing() {
        Held held = holds.get();
        return held == null || held.nothing();
    }

    /** For tests: the lock queue state asked for by its name. */
    public boolean holdsCoordinator(PlayerId player) {
        Held held = holds.get();
        return held != null && player.equals(held.coordinator);
    }

    /** For tests: the lock queue state asked for by its name. */
    public boolean topologyHasQueuedThread(Thread thread) {
        return topology.hasQueuedThread(thread);
    }

    /** For tests: the lock queue state asked for by its name. */
    public int topologyQueueLength() {
        return topology.getQueueLength();
    }

    /** For tests: the lock queue state asked for by its name. */
    public boolean coordinatorHasQueuedThread(PlayerId player, Thread thread) {
        ReentrantLock lock = coordinators.get(player);
        return lock != null && lock.hasQueuedThread(thread);
    }

    /** For tests: the lock queue state asked for by its name. */
    public int coordinatorQueueLength(PlayerId player) {
        ReentrantLock lock = coordinators.get(player);
        return lock == null ? 0 : lock.getQueueLength();
    }

    /** For tests: the lock queue state asked for by its name. */
    public boolean volumeHasQueuedThread(PlayerId player, Thread thread) {
        ReentrantLock lock = volumes.get(player);
        return lock != null && lock.hasQueuedThread(thread);
    }

    /** For tests: the lock queue state asked for by its name. */
    public int volumeQueueLength(PlayerId player) {
        ReentrantLock lock = volumes.get(player);
        return lock == null ? 0 : lock.getQueueLength();
    }

    /** For tests: the lock queue state asked for by its name. */
    public int volumeWriteQueueLength(PlayerId player) {
        ReentrantLock lock = volumeWrites.get(player);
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
        if (held.volumeWrite != null) {
            throw new IllegalStateException(lock + " cannot be taken while holding a volume-write lock (level 3)");
        }
        if (held.coordinator != null || held.volume != null) {
            throw new IllegalStateException(lock + " cannot be taken while holding a coordinator or volume lock");
        }
    }
}
