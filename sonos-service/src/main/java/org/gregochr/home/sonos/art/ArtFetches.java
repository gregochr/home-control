package org.gregochr.home.sonos.art;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtPath;
import org.gregochr.home.sonos.device.ArtRedirects;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.ArtSource;
import org.gregochr.home.sonos.device.ArtSourceKey;
import org.gregochr.home.sonos.device.Fetched;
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
 *
 * <p>An outside host may answer with a redirect, which is followed at most once (ADR-0034). The hop is a re-entry:
 * the first fetch ends and returns every slot it held, and only then is the {@code Location} checked (by
 * {@link ArtRedirects} and the guarded {@link ArtRules}, from scratch) and the target fetched as a new outside fetch,
 * with its own rate token, lookup and slots, inside the same deadline. Nothing is held across the hop, so a redirect
 * to the same host, or two redirects that cross, cannot wait on each other. A second redirect is refused.
 */
final class ArtFetches {

    /** The most outside fetches a minute across the service. */
    static final int OUTSIDE_PER_MINUTE = 60;

    private static final String FROM_SPEAKER = "speaker";
    private static final String FROM_OUTSIDE = "outside";
    private static final int HOPS = 1;

    private final ArtSource source;
    private final OutsideArtSource outside;
    private final ArtRules rules;
    private final LongSupplier ticker;
    private final FetchSlots slots;
    private final OutsideRate rate;

    ArtFetches(ArtSource source, OutsideArtSource outside, ArtRules rules, ArtLimits limits, LongSupplier ticker) {
        this(source, outside, rules, limits, ticker, new WaiterBudget(limits.waiters()));
    }

    ArtFetches(ArtSource source, OutsideArtSource outside, ArtRules rules, ArtLimits limits, LongSupplier ticker,
               WaiterBudget waiters) {
        this(source, outside, rules, ticker, new FetchSlots(limits, ticker, waiters),
            new OutsideRate(ticker, OUTSIDE_PER_MINUTE));
    }

    ArtFetches(ArtSource source, OutsideArtSource outside, ArtRules rules, LongSupplier ticker, FetchSlots slots,
               OutsideRate rate) {
        this.source = source;
        this.outside = outside;
        this.rules = rules;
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
     * A redirect the host answers with is followed once, as described on the class.
     *
     * @param target the host and path
     * @param deadline when the whole of it must be over, the lookups, the waits for the slots and the fetches together
     * @return the answer; busy if the rate is reached (before any lookup), the lookups are full or no slot was free
     */
    ArtAnswer loadOutside(OutsideTarget target, Deadline deadline) {
        return loadOutside(target, deadline, HOPS);
    }

    /**
     * Fetches from an outside host, following a redirect while hops are left.
     *
     * @param target the host and path
     * @param deadline when the whole of it must be over, every hop together
     * @param hopsLeft how many redirects may still be followed; 0 refuses the next one
     * @return the answer
     */
    ArtAnswer loadOutside(OutsideTarget target, Deadline deadline, int hopsLeft) {
        return hop(target, deadline, hopsLeft, ticker.getAsLong());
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

    /**
     * How many of the service's own fetch slots are held now. A test hook.
     *
     * @return the number held, 0 when every one is back
     */
    int globalHeld() {
        return slots.globalHeld();
    }

    /**
     * How many of the outside fetch slots are held now. A test hook.
     *
     * @return the number held, 0 when every one is back
     */
    int outsideHeld() {
        return slots.outsideHeld();
    }

    private ArtAnswer hop(OutsideTarget target, Deadline deadline, int hopsLeft, long started) {
        boolean redirected = hopsLeft < HOPS;
        if (redirected && deadline.hasPassed()) {
            return settled(new ArtResult.TimedOut(), started, true);
        }
        if (redirected && Thread.currentThread().isInterrupted()) {
            return settled(new ArtResult.Interrupted(), started, true);
        }
        if (!rate.hasToken()) {
            return ArtAnswer.BUSY;
        }
        return switch (outside.resolve(target.host(), deadline)) {
            case OutsideArtSource.Resolution.Failed failed -> settled(failed.result(), started, redirected);
            case OutsideArtSource.Resolution.Pinned pinned -> slotted(target, pinned, deadline, hopsLeft, started);
        };
    }

    /** Runs the fetch with its slots; if it was redirected, the slots are back before the redirect is looked at. */
    private ArtAnswer slotted(OutsideTarget target, OutsideArtSource.Resolution.Pinned pinned, Deadline deadline,
                              int hopsLeft, long started) {
        AtomicReference<String> moved = new AtomicReference<>();
        ArtAnswer answer = slots.run(new ArtSourceKey.Host(target.host()), deadline,
            () -> rated(target, pinned, deadline, hopsLeft, started, moved));
        String location = moved.get();
        if (location == null) {
            return answer;
        }
        Optional<OutsideTarget> next = ArtRedirects.resolve(target, location).flatMap(rules::outside);
        return next.isPresent() ? hop(next.get(), deadline, hopsLeft - 1, started)
            : settled(new ArtResult.Refused(ArtRefusal.REDIRECT), started, true);
    }

    private ArtAnswer rated(OutsideTarget target, OutsideArtSource.Resolution.Pinned pinned, Deadline deadline,
                            int hopsLeft, long started, AtomicReference<String> moved) {
        if (!rate.tryAcquire()) {
            return ArtAnswer.BUSY;
        }
        return switch (outside.fetch(target, pinned, deadline)) {
            case Fetched.Done done -> settled(done.result(), started, hopsLeft < HOPS);
            case Fetched.Moved redirect when hopsLeft > 0 -> {
                // Not an answer: the slots are given back first, and the caller follows it.
                moved.set(redirect.location());
                yield ArtAnswer.BUSY;
            }
            case Fetched.Moved _ -> settled(new ArtResult.Refused(ArtRefusal.REDIRECT), started, true);
        };
    }

    private ArtAnswer settled(ArtResult result, long started, boolean redirected) {
        return ArtAnswers.settled(result, ticker.getAsLong() - started, FROM_OUTSIDE, redirected);
    }
}
