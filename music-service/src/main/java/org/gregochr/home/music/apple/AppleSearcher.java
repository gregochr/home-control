package org.gregochr.home.music.apple;

import java.time.Duration;
import java.util.List;
import java.util.function.LongSupplier;

import org.gregochr.home.music.provider.Found;
import org.gregochr.home.music.provider.Searcher;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.time.Deadline;

/** Searches Apple, within the limit: a search waits at most 2 s for its turn. */
final class AppleSearcher implements Searcher {

    static final Duration TURN = Duration.ofSeconds(2);

    private final AppleApi api;
    private final CallGate gate;
    private final SearchCache cache;
    private final LongSupplier ticker;

    AppleSearcher(AppleApi api, CallGate gate, SearchCache cache, LongSupplier ticker) {
        this.api = api;
        this.gate = gate;
        this.cache = cache;
        this.ticker = ticker;
    }

    @Override
    public void requireAvailable() {
        // Set up, or this would be AppleOff.
    }

    @Override
    public List<Found> search(MusicItem.Type type, String term) {
        return cache.get(new SearchCache.Key(type, term), () -> ask(type, term));
    }

    private List<Found> ask(MusicItem.Type type, String term) {
        try {
            if (!gate.acquire(CallGate.Use.SEARCH, Deadline.after(ticker, TURN))) {
                throw gate.closed() ? Refusals.shuttingDown() : Refusals.busy();
            }
            try {
                return api.search(type, term);
            } finally {
                gate.release();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw Refusals.shuttingDown();
        } catch (AppleFailure e) {
            throw Refusals.unavailable("Apple did not give an answer");
        }
    }
}
