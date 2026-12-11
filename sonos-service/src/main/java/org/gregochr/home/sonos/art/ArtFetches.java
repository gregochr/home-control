package org.gregochr.home.sonos.art;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
 * one of the service's own (four at once), each waited for no longer than {@link ArtLimits#slotWait()} and by no more
 * than {@link ArtLimits#waiters()} requests; a request that gets no slot is {@code busy}. It never holds a lock while
 * it fetches. It logs one DEBUG line per fetch: the outcome's kind, the sniffed type, the size and the milliseconds,
 * and never a reference, a path, an art id or a player.
 */
final class ArtFetches {

    private static final Logger LOG = LoggerFactory.getLogger(ArtFetches.class);
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private final ArtSource source;
    private final ArtLimits limits;
    private final LongSupplier ticker;
    private final Semaphore global;
    private final ConcurrentHashMap<PlayerId, Semaphore> perPlayer = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<PlayerId, AtomicInteger> waiting = new ConcurrentHashMap<>();

    ArtFetches(ArtSource source, ArtLimits limits, LongSupplier ticker) {
        this.source = source;
        this.limits = limits;
        this.ticker = ticker;
        this.global = new Semaphore(limits.slots());
    }

    /**
     * Fetches, on the calling thread, once it has its slots.
     *
     * @param player the speaker to ask
     * @param path what to ask for
     * @return the answer; busy if no slot was free in time
     */
    ArtAnswer load(PlayerId player, ArtPath path) {
        Semaphore mine = perPlayer.computeIfAbsent(player, _ -> new Semaphore(limits.slotsPerPlayer()));
        if (!tryAcquire(player, mine)) {
            return ArtAnswer.BUSY;
        }
        try {
            if (!tryAcquire(player, global)) {
                return ArtAnswer.BUSY;
            }
            try {
                return fetched(player, path);
            } finally {
                global.release();
            }
        } finally {
            mine.release();
        }
    }

    /**
     * How many requests are waiting for a slot against a speaker. A test hook.
     *
     * @param player the speaker
     * @return the number waiting
     */
    int slotWaiters(PlayerId player) {
        AtomicInteger count = waiting.get(player);
        return count == null ? 0 : count.get();
    }

    private boolean tryAcquire(PlayerId player, Semaphore slot) {
        AtomicInteger count = waiting.computeIfAbsent(player, _ -> new AtomicInteger());
        if (count.incrementAndGet() > limits.waiters()) {
            count.decrementAndGet();
            return false;
        }
        try {
            return slot.tryAcquire(limits.slotWait().toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            count.decrementAndGet();
        }
    }

    private ArtAnswer fetched(PlayerId player, ArtPath path) {
        long started = ticker.getAsLong();
        ArtResult result = source.fetch(player, path, Deadline.after(ticker, limits.fetchTimeout()));
        ArtAnswer answer = switch (result) {
            case ArtResult.Image image -> new ArtAnswer.Image(image);
            case ArtResult.Refused _, ArtResult.NotFound _ -> ArtAnswer.NO_ART;
            case ArtResult.SpeakerError _ -> ArtAnswer.DEVICE_ERROR;
            case ArtResult.TimedOut _ -> ArtAnswer.TIMED_OUT;
            case ArtResult.SourceGone _ -> ArtAnswer.SOURCE_GONE;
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
        LOG.debug("Art fetch ended: outcome={} type={} bytes={} elapsedMs={}", result.getClass().getSimpleName(),
            type, size, elapsedNanos / NANOS_PER_MILLI);
    }
}
