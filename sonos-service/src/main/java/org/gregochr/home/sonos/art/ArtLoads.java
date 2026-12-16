package org.gregochr.home.sonos.art;

import java.util.function.LongSupplier;

import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.ArtShape;
import org.gregochr.home.sonos.device.ArtSource;
import org.gregochr.home.sonos.device.ArtSourceKey;
import org.gregochr.home.sonos.device.OutsideArtSource;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RoomArtView;

/**
 * Gets the answer for one piece of art that has passed the shape rules: {@link ArtPolicy} says whether a speaker or
 * an outside host is to be asked (or nobody, or a speaker that is offline), and then the {@link ArtCache} and its
 * single flight serve it, or run the {@link ArtFetches}. The cache is keyed by the source, a speaker or an outside
 * host (ADR-0032), and one {@link WaiterBudget} is shared by the cache's followers and the slot waiters.
 */
final class ArtLoads {

    private final ArtPolicy policy;
    private final ArtCache cache;
    private final ArtFetches fetches;

    ArtLoads(SonosTransport transport, ArtSource source, OutsideArtSource outside, ArtRules rules,
             ArtLimits limits, LongSupplier ticker) {
        this.policy = new ArtPolicy(transport, source);
        WaiterBudget waiters = new WaiterBudget(limits.waiters());
        this.cache = new ArtCache(ticker, limits, ArtCache.POST_FETCH_GRACE, waiters);
        this.fetches = new ArtFetches(source, outside, rules, limits, ticker, waiters);
    }

    /**
     * Answers for a reference.
     *
     * @param target what the reference names
     * @param wanted the room or favourite it is the art of, whose id the answer is kept under
     * @return the answer
     */
    ArtAnswer load(ArtShape.Target target, RoomArtView wanted) {
        return switch (policy.choose(target, wanted.coordinator(), wanted.topology())) {
            case ArtPolicy.NoSource _ -> ArtAnswer.NO_ART;
            case ArtPolicy.Offline offline -> new ArtAnswer.Offline(offline.detail());
            case ArtPolicy.Chosen chosen -> cache.get(
                new ArtCache.Key(new ArtSourceKey.Player(chosen.player()), wanted.id()),
                deadline -> fetches.load(chosen.player(), chosen.path(), deadline));
            case ArtPolicy.Hosted hosted -> cache.get(
                new ArtCache.Key(new ArtSourceKey.Host(hosted.target().host()), wanted.id()),
                deadline -> fetches.loadOutside(hosted.target(), deadline));
        };
    }

    /**
     * How many requests are waiting for a slot, against any source. A test hook.
     *
     * @return the number waiting
     */
    int slotWaiters() {
        return fetches.slotWaiters();
    }

    /**
     * How many requests wait for a fetch another request leads. A test hook.
     *
     * @return the number of followers
     */
    int followers() {
        return cache.followers();
    }
}
