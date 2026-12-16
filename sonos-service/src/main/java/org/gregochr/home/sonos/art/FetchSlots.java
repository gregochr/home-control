package org.gregochr.home.sonos.art;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtSourceKey;

/**
 * The slots a fetch needs: one against its source (one at a time, a speaker or an outside host), for an outside host
 * one of the {@link #OUTSIDE_SLOTS} outside ones, and one of the service's own (four at once). Each is waited for
 * within one budget, {@link ArtLimits#slotWait()} (and never past the flight's deadline), by no more than
 * {@link ArtLimits#waiters()} requests in all (one {@link WaiterBudget}, shared with the followers of a flight); a
 * request that gets no slot is {@code busy}. The work runs on the calling thread with its slots held, and no lock is
 * held while it does.
 */
final class FetchSlots {

    /**
     * How many of the service's own slots outside fetches may hold at once (ADR-0032), so that slow outside hosts can
     * never take them all and speaker art always has the rest.
     */
    static final int OUTSIDE_SLOTS = 2;

    private final ArtLimits limits;
    private final LongSupplier ticker;
    private final Semaphore global;
    private final Semaphore outside;
    private final int outsideCapacity;
    private final SourceSlots sources;
    private final WaiterBudget waiters;

    FetchSlots(ArtLimits limits, LongSupplier ticker, WaiterBudget waiters) {
        this.limits = limits;
        this.ticker = ticker;
        this.waiters = waiters;
        this.global = new Semaphore(limits.slots());
        this.outsideCapacity = Math.max(1, Math.min(OUTSIDE_SLOTS, limits.slots() / 2));
        this.outside = new Semaphore(outsideCapacity);
        this.sources = new SourceSlots(limits.slotsPerPlayer());
    }

    /**
     * Runs work once its slots are held: the source's, for an outside host one of the {@link #OUTSIDE_SLOTS} outside
     * ones, and one of the service's own.
     *
     * @param key the source the work is against
     * @param deadline when the whole of it must be over, the wait for the slots and the work together
     * @param work what to do with the slots held
     * @return the work's answer; busy if no slot was free in time
     */
    ArtAnswer run(ArtSourceKey key, Deadline deadline, Supplier<ArtAnswer> work) {
        Deadline budget = Deadline.after(ticker, limits.slotWait()).earlier(deadline);
        if (!take(budget, () -> sources.tryAcquire(key), nanos -> sources.tryAcquire(key, nanos))) {
            return ArtAnswer.BUSY;
        }
        try {
            return withOutsideCap(key, budget, work);
        } finally {
            sources.release(key);
        }
    }

    private ArtAnswer withOutsideCap(ArtSourceKey key, Deadline budget, Supplier<ArtAnswer> work) {
        if (!(key instanceof ArtSourceKey.Host)) {
            return withGlobal(budget, work);
        }
        if (!take(budget, outside)) {
            return ArtAnswer.BUSY;
        }
        try {
            return withGlobal(budget, work);
        } finally {
            outside.release();
        }
    }

    private ArtAnswer withGlobal(Deadline budget, Supplier<ArtAnswer> work) {
        if (!take(budget, global)) {
            return ArtAnswer.BUSY;
        }
        try {
            return work.get();
        } finally {
            global.release();
        }
    }

    /**
     * How many requests are waiting for a slot, against any source. A test hook.
     *
     * @return the number waiting
     */
    int slotWaiters() {
        return waiters.slots();
    }

    /**
     * How many sources hold a slot now. A test hook.
     *
     * @return the number of sources, 0 when every slot is back
     */
    int sourcesHeld() {
        return sources.sources();
    }

    /**
     * How many of the service's own slots are held now. A test hook.
     *
     * @return the number held, 0 when every one is back
     */
    int globalHeld() {
        return limits.slots() - global.availablePermits();
    }

    /**
     * How many of the outside slots are held now. A test hook.
     *
     * @return the number held, 0 when every one is back
     */
    int outsideHeld() {
        return outsideCapacity - outside.availablePermits();
    }

    private boolean take(Deadline budget, Semaphore semaphore) {
        return take(budget, semaphore::tryAcquire, nanos -> semaphore.tryAcquire(nanos, TimeUnit.NANOSECONDS));
    }

    /** Takes a slot at once if there is one, else waits for one within the budget, as one of the capped waiters. */
    private boolean take(Deadline budget, BooleanSupplier now, TimedTake timed) {
        if (now.getAsBoolean()) {
            return true;
        }
        if (!waiters.tryEnter(WaiterBudget.Kind.SLOT)) {
            return false;
        }
        try {
            return timed.take(budget.remainingNanos());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            waiters.leave(WaiterBudget.Kind.SLOT);
        }
    }

    /** A take that waits up to some nanoseconds. */
    @FunctionalInterface
    private interface TimedTake {
        boolean take(long nanos) throws InterruptedException;
    }
}
