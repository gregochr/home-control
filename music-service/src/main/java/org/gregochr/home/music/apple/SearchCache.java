package org.gregochr.home.music.apple;

import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.music.provider.Found;
import org.gregochr.home.platform.core.media.MusicItem;

/**
 * Equal searches share an answer: one already being asked is waited for, and one answered is kept for a day. At most
 * 200 answers are kept, the least used going first. A failure is shared with those waiting and never kept.
 */
final class SearchCache {

    static final int MAX_ENTRIES = 200;
    static final Duration KEPT = Duration.ofDays(1);

    record Key(MusicItem.Type type, String term) {

        @Override
        public String toString() {
            return "Key[" + type.label() + "]";
        }
    }

    private record Stored(List<Found> found, long at) {
    }

    private final LongSupplier ticker;
    private final Map<Key, Stored> answers = new LinkedHashMap<>(16, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, Stored> eldest) {
            return size() > MAX_ENTRIES;
        }
    };
    private final Map<Key, CompletableFuture<List<Found>>> asking = new HashMap<>();
    private final Runnable aboutToShare;

    SearchCache(LongSupplier ticker) {
        this(ticker, () -> { });
    }

    /** As above, telling a test when a caller is about to wait for another's answer. */
    SearchCache(LongSupplier ticker, Runnable aboutToShare) {
        this.ticker = ticker;
        this.aboutToShare = aboutToShare;
    }

    List<Found> get(Key key, Supplier<List<Found>> ask) {
        CompletableFuture<List<Found>> mine = new CompletableFuture<>();
        CompletableFuture<List<Found>> theirs;
        synchronized (this) {
            Stored stored = answers.get(key);
            if (stored != null && ticker.getAsLong() - stored.at() < KEPT.toNanos()) {
                return stored.found();
            }
            theirs = asking.putIfAbsent(key, mine);
        }
        if (theirs == null) {
            return ask(key, ask, mine);
        }
        aboutToShare.run();
        return share(theirs);
    }

    private List<Found> ask(Key key, Supplier<List<Found>> ask, CompletableFuture<List<Found>> mine) {
        try {
            List<Found> found = ask.get();
            synchronized (this) {
                answers.put(key, new Stored(found, ticker.getAsLong()));
            }
            mine.complete(found);
            return found;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            synchronized (this) {
                asking.remove(key);
            }
            // An Error leaves the future open: those waiting must not wait for ever.
            mine.completeExceptionally(new IllegalStateException("The search ended without an answer"));
        }
    }

    private static List<Found> share(CompletableFuture<List<Found>> theirs) {
        try {
            return theirs.join();
        } catch (CompletionException e) {
            // Only a RuntimeException is ever put in: see ask().
            throw (RuntimeException) e.getCause();
        }
    }
}
