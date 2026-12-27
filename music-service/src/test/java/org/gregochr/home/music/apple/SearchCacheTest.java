package org.gregochr.home.music.apple;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.gregochr.home.music.provider.Found;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;

class SearchCacheTest {

    private final ManualClock clock = new ManualClock();
    private final CountDownLatch sharing = new CountDownLatch(1);
    private final SearchCache cache = new SearchCache(clock.ticker(), sharing::countDown);
    private final AtomicInteger asked = new AtomicInteger();

    private static SearchCache.Key key(String term) {
        return new SearchCache.Key(MusicItem.Type.ALBUM, term);
    }

    private List<Found> get(String term) {
        return cache.get(key(term), () -> {
            asked.incrementAndGet();
            return List.of();
        });
    }

    @Test
    void anAnswerIsKeptForADayAndNoLonger() {
        get("a");
        clock.advance(SearchCache.KEPT.minusNanos(1));
        get("a");
        assertThat(asked).hasValue(1);

        clock.advance(Duration.ofNanos(1));
        get("a");

        assertThat(asked).hasValue(2);
    }

    @Test
    void theKeptAnswerIsTheOneGiven() {
        List<Found> answer = List.of(new Found(
            new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.ALBUM, "1"), "n", "a"));
        cache.get(key("a"), () -> answer);

        assertThat(get("a")).isEqualTo(answer);
        assertThat(asked).hasValue(0);
    }

    @Test
    void theTypeIsPartOfTheSearch() {
        get("a");

        cache.get(new SearchCache.Key(MusicItem.Type.TRACK, "a"), () -> {
            asked.incrementAndGet();
            return List.of();
        });

        assertThat(asked).hasValue(2);
    }

    @Test
    void twoHundredAreKeptAndTheLeastUsedGoesFirst() {
        for (int term = 0; term < SearchCache.MAX_ENTRIES; term++) {
            get("t" + term);
        }
        get("t0");
        get("one more");
        assertThat(asked).hasValue(SearchCache.MAX_ENTRIES + 1);

        get("t0");
        assertThat(asked).hasValue(SearchCache.MAX_ENTRIES + 1);
        get("t1");

        assertThat(asked).hasValue(SearchCache.MAX_ENTRIES + 2);
    }

    @Test
    void aKeyDoesNotPrintTheWords() {
        assertThat(key("private words").toString()).contains("album").doesNotContain("private");
    }

    @Test
    void aFailureIsNotKept() {
        assertThatThrownBy(() -> cache.get(key("a"), () -> {
            throw Refusals.busy();
        })).hasMessageContaining("Busy");

        get("a");

        assertThat(asked).hasValue(1);
    }

    @Test
    void anEqualSearchWaitsForTheOneBeingAskedAndSharesItsAnswer() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        List<Found> answer = List.of(new Found(
            new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.ALBUM, "1"), "n", "a"));
        CompletableFuture<List<Found>> first = start(() -> {
            await(release);
            return answer;
        });

        CompletableFuture<List<Found>> second = start(() -> {
            throw new AssertionError("the second must not ask");
        });
        assertThat(sharing.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        release.countDown();

        assertThat(first.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isEqualTo(answer);
        assertThat(second.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isEqualTo(answer);
    }

    @Test
    void thoseWaitingGetTheSameRefusal() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<List<Found>> first = start(() -> {
            await(release);
            throw Refusals.busy();
        });
        CompletableFuture<List<Found>> second = start(List::of);
        assertThat(sharing.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        release.countDown();

        assertRefused(first);
        assertRefused(second);
    }

    @Test
    void anErrorDoesNotLeaveThoseWaitingForEver() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<List<Found>> first = start(() -> {
            await(release);
            throw new AssertionError("broken");
        });
        CompletableFuture<List<Found>> second = start(List::of);
        assertThat(sharing.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        release.countDown();

        assertThatThrownBy(() -> first.get(TestPatience.SECONDS, TimeUnit.SECONDS))
            .isInstanceOf(ExecutionException.class).hasRootCauseInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> second.get(TestPatience.SECONDS, TimeUnit.SECONDS))
            .isInstanceOf(ExecutionException.class).hasRootCauseInstanceOf(IllegalStateException.class);
    }

    private static void assertRefused(CompletableFuture<List<Found>> search) {
        assertThatThrownBy(() -> search.get(TestPatience.SECONDS, TimeUnit.SECONDS))
            .isInstanceOf(ExecutionException.class).hasMessageContaining("Busy");
    }

    /** Searches on another thread; the first to start is the one that asks. */
    private CompletableFuture<List<Found>> start(Supplier<List<Found>> ask) throws InterruptedException {
        CompletableFuture<List<Found>> result = new CompletableFuture<>();
        CountDownLatch asking = new CountDownLatch(1);
        boolean isFirst = asked.getAndIncrement() == 0;
        Thread.ofVirtual().start(() -> {
            try {
                result.complete(cache.get(key("a"), () -> {
                    asking.countDown();
                    return ask.get();
                }));
            } catch (Throwable e) {
                result.completeExceptionally(e);
            }
        });
        if (isFirst) {
            assertThat(asking.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        }
        return result;
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
