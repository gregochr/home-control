package org.gregochr.home.sonos.art;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtSourceKey;

/**
 * The slots a fetch needs: one against its source (one at a time, a speaker or an outside host) and one of the
 * service's own (four at once). Both are waited for within one budget, {@link ArtLimits#slotWait()} (and never past
 * the flight's deadline), by no more than {@link ArtLimits#waiters()} requests in all (one {@link WaiterBudget},
 * shared with the followers of a flight); a request that gets no slot is {@code busy}. The work runs on the calling
 * thread with both slots held, and no lock is held while it does.
 */
final class FetchSlots {

    private final ArtLimits limits;
    private final LongSupplier ticker;
    private final Semaphore global;
    private final SourceSlots sources;
    private final WaiterBudget waiters;

    FetchSlots(ArtLimits limits, LongSupplier ticker, WaiterBudget waiters) {
        this.limits = limits;
        this.ticker = ticker;
        this.waiters = waiters;
        this.global = new Semaphore(limits.slots());
        this.sources = new SourceSlots(limits.slotsPerPlayer());
    }

    /**
     * Runs work once both slots are held.
     *
     * @param key the source the work is against
     * @param deadline when the whole of it must be over, the wait for the slots and the work together
     * @param work what to do with the slots held
     * @return the work's answer; busy if no slot was free in time
     */
    ArtAnswer run(ArtSourceKey key, Deadline deadline, Supplier<ArtAnswer> work) {
        Deadline budget = Deadline.after(ticker, limits.slotWait()).earlier(deadline);
        if (!acquire(key, budget)) {
            return ArtAnswer.BUSY;
        }
        try {
            if (!tryAcquire(budget)) {
                return ArtAnswer.BUSY;
            }
            try {
                return work.get();
            } finally {
                global.release();
            }
        } finally {
            sources.release(key);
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

    private boolean acquire(ArtSourceKey key, Deadline budget) {
        if (sources.tryAcquire(key)) {
            return true;
        }
        if (!waiters.tryEnter(WaiterBudget.Kind.SLOT)) {
            return false;
        }
        try {
            return sources.tryAcquire(key, Math.max(0, budget.remainingNanos()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            waiters.leave(WaiterBudget.Kind.SLOT);
        }
    }

    private boolean tryAcquire(Deadline budget) {
        if (global.tryAcquire()) {
            return true;
        }
        if (!waiters.tryEnter(WaiterBudget.Kind.SLOT)) {
            return false;
        }
        try {
            return global.tryAcquire(Math.max(0, budget.remainingNanos()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            waiters.leave(WaiterBudget.Kind.SLOT);
        }
    }
}
