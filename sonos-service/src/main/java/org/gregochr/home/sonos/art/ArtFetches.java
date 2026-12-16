package org.gregochr.home.sonos.art;

import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtPath;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.ArtSource;
import org.gregochr.home.sonos.device.ArtSourceKey;
import org.gregochr.home.sonos.device.OutsideArtSource;
import org.gregochr.home.sonos.device.OutsideTarget;
import org.gregochr.home.sonos.device.PlayerId;

/**
 * Runs one art fetch against a speaker or an outside host under the service's bounds (the slots of
 * {@link FetchSlots}, one DEBUG line per fetch from {@link ArtAnswers}). It never holds a lock while it fetches.
 *
 * <p>An outside fetch (ADR-0032) first looks its host up, before any slot is taken, so a resolver that never
 * answers cannot hold back speaker art. Then it takes its host's slot and a global one, and a token from the
 * {@linkplain #OUTSIDE_PER_MINUTE per-minute rate}; with no token it is {@code busy}, and nothing is kept.
 */
final class ArtFetches {

    /** The most outside fetches a minute across the service. */
    static final int OUTSIDE_PER_MINUTE = 60;

    private static final String FROM_SPEAKER = "speaker";
    private static final String FROM_OUTSIDE = "outside";

    private final ArtSource source;
    private final OutsideArtSource outside;
    private final LongSupplier ticker;
    private final FetchSlots slots;
    private final OutsideRate rate;

    ArtFetches(ArtSource source, OutsideArtSource outside, ArtLimits limits, LongSupplier ticker) {
        this(source, outside, limits, ticker, new WaiterBudget(limits.waiters()));
    }

    ArtFetches(ArtSource source, OutsideArtSource outside, ArtLimits limits, LongSupplier ticker,
               WaiterBudget waiters) {
        this(source, outside, ticker, new FetchSlots(limits, ticker, waiters),
            new OutsideRate(ticker, OUTSIDE_PER_MINUTE));
    }

    ArtFetches(ArtSource source, OutsideArtSource outside, LongSupplier ticker, FetchSlots slots, OutsideRate rate) {
        this.source = source;
        this.outside = outside;
        this.ticker = ticker;
        this.slots = slots;
        this.rate = rate;
    }

    /**
     * Fetches from a speaker, on the calling thread, once it has its slots.
     *
     * @param player the speaker to ask
     * @param path what to ask for
     * @param deadline when the whole of it must be over, the wait for the slots and the fetch together
     * @return the answer; busy if no slot was free in time
     */
    ArtAnswer load(PlayerId player, ArtPath path, Deadline deadline) {
        return slots.run(new ArtSourceKey.Player(player), deadline, () -> {
            long started = ticker.getAsLong();
            ArtResult result = source.fetch(player, path, deadline);
            return ArtAnswers.settled(result, ticker.getAsLong() - started, FROM_SPEAKER);
        });
    }

    /**
     * Fetches from an outside host, on the calling thread: looks the name up, then takes its slots and a rate token.
     *
     * @param target the host and path
     * @param deadline when the whole of it must be over, the lookup, the wait for the slots and the fetch together
     * @return the answer; busy if the rate is reached (before any lookup), the lookups are full or no slot was free
     */
    ArtAnswer loadOutside(OutsideTarget target, Deadline deadline) {
        if (!rate.hasToken()) {
            return ArtAnswer.BUSY;
        }
        long started = ticker.getAsLong();
        return switch (outside.resolve(target.host(), deadline)) {
            case OutsideArtSource.Resolution.Failed failed ->
                ArtAnswers.settled(failed.result(), ticker.getAsLong() - started, FROM_OUTSIDE);
            case OutsideArtSource.Resolution.Pinned pinned -> slots.run(new ArtSourceKey.Host(target.host()),
                deadline, () -> rated(target, pinned, deadline));
        };
    }

    /**
     * How many requests are waiting for a slot, against any source. A test hook.
     *
     * @return the number waiting
     */
    int slotWaiters() {
        return slots.slotWaiters();
    }

    /**
     * How many sources hold a slot now. A test hook.
     *
     * @return the number of sources, 0 when every slot is back
     */
    int sourcesHeld() {
        return slots.sourcesHeld();
    }

    private ArtAnswer rated(OutsideTarget target, OutsideArtSource.Resolution.Pinned pinned, Deadline deadline) {
        if (!rate.tryAcquire()) {
            return ArtAnswer.BUSY;
        }
        long started = ticker.getAsLong();
        ArtResult result = outside.fetch(target, pinned, deadline);
        return ArtAnswers.settled(result, ticker.getAsLong() - started, FROM_OUTSIDE);
    }
}
