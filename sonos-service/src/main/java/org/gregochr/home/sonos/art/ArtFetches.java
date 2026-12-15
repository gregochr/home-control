package org.gregochr.home.sonos.art;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtPath;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.ArtSource;
import org.gregochr.home.sonos.device.PlayerId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs one art fetch against a speaker under the service's bounds: a slot against that speaker (one at a time) and
 * one of the service's own (four at once). Both are waited for within one budget, {@link ArtLimits#slotWait()} (and
 * never past the flight's deadline), by no more than {@link ArtLimits#waiters()} requests in all (one
 * {@link WaiterBudget}, shared with the followers of a flight), whatever the speaker; a request that gets no slot is
 * {@code busy}. It never holds a lock while it fetches. It logs one DEBUG
 * line per fetch: the outcome's kind (a refusal's kind too), the sniffed type, the size and the milliseconds, and
 * never a reference, a path, an art id or a player.
 */
final class ArtFetches {

    private static final Logger LOG = LoggerFactory.getLogger(ArtFetches.class);
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private final ArtSource source;
    private final ArtLimits limits;
    private final LongSupplier ticker;
    private final Semaphore global;
    private final ConcurrentHashMap<PlayerId, Semaphore> perPlayer = new ConcurrentHashMap<>();
    private final WaiterBudget waiters;

    ArtFetches(ArtSource source, ArtLimits limits, LongSupplier ticker) {
        this(source, limits, ticker, new WaiterBudget(limits.waiters()));
    }

    ArtFetches(ArtSource source, ArtLimits limits, LongSupplier ticker, WaiterBudget waiters) {
        this.source = source;
        this.limits = limits;
        this.ticker = ticker;
        this.waiters = waiters;
        this.global = new Semaphore(limits.slots());
    }

    /**
     * Fetches, on the calling thread, once it has its slots.
     *
     * @param player the speaker to ask
     * @param path what to ask for
     * @param deadline when the whole of it must be over, the wait for the slots and the fetch together
     * @return the answer; busy if no slot was free in time
     */
    ArtAnswer load(PlayerId player, ArtPath path, Deadline deadline) {
        Deadline slotBudget = Deadline.after(ticker, limits.slotWait()).earlier(deadline);
        Semaphore mine = perPlayer.computeIfAbsent(player, _ -> new Semaphore(limits.slotsPerPlayer()));
        if (!tryAcquire(mine, slotBudget)) {
            return ArtAnswer.BUSY;
        }
        try {
            if (!tryAcquire(global, slotBudget)) {
                return ArtAnswer.BUSY;
            }
            try {
                return fetched(player, path, deadline);
            } finally {
                global.release();
            }
        } finally {
            mine.release();
        }
    }

    /**
     * How many requests are waiting for a slot, against any speaker. A test hook.
     *
     * @return the number waiting
     */
    int slotWaiters() {
        return waiters.slots();
    }

    private boolean tryAcquire(Semaphore slot, Deadline budget) {
        if (slot.tryAcquire()) {
            return true;
        }
        if (!waiters.tryEnter(WaiterBudget.Kind.SLOT)) {
            return false;
        }
        try {
            return slot.tryAcquire(Math.max(0, budget.remainingNanos()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            waiters.leave(WaiterBudget.Kind.SLOT);
        }
    }

    private ArtAnswer fetched(PlayerId player, ArtPath path, Deadline deadline) {
        long started = ticker.getAsLong();
        ArtResult result = source.fetch(player, path, deadline);
        ArtAnswer answer = switch (result) {
            case ArtResult.Image image -> new ArtAnswer.Image(image);
            case ArtResult.Refused _, ArtResult.NotFound _ -> ArtAnswer.NO_ART;
            case ArtResult.SpeakerError _ -> ArtAnswer.DEVICE_ERROR;
            case ArtResult.TimedOut _ -> ArtAnswer.TIMED_OUT;
            case ArtResult.SourceGone _ -> ArtAnswer.SOURCE_GONE;
            case ArtResult.Interrupted _, ArtResult.Busy _ -> ArtAnswer.BUSY;
        };
        log(result, ticker.getAsLong() - started);
        return answer;
    }

    private static void log(ArtResult result, long elapsedNanos) {
        if (!LOG.isDebugEnabled()) {
            return;
        }
        String type = result instanceof ArtResult.Image image ? image.type().name() : "none";
        int size = result instanceof ArtResult.Image image ? image.size() : 0;
        String outcome = result instanceof ArtResult.Refused refused ? "Refused:" + refused.reason().label()
            : result.getClass().getSimpleName();
        LOG.debug("Art fetch ended: outcome={} type={} bytes={} elapsedMs={}", outcome, type, size,
            elapsedNanos / NANOS_PER_MILLI);
    }
}
