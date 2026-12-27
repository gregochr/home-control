package org.gregochr.home.music.apple;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.AdvancingWaiter;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.junit.jupiter.api.Test;

class AppleSearcherTest {

    private final ManualClock clock = new ManualClock();
    private final LongSupplier ticker = clock.ticker();
    private final StubApple apple = new StubApple();
    private final CallGate gate = new CallGate(ticker, new AdvancingWaiter(clock));
    private final AppleSearcher searcher = new AppleSearcher(new AppleApi(apple, "gb"), gate,
        new SearchCache(ticker), ticker);

    private void search(String term) {
        searcher.search(MusicItem.Type.ALBUM, term);
    }

    private static void assertRefused(Runnable search, ProblemType type) {
        assertThatThrownBy(search::run).isInstanceOfSatisfying(CommandRejectedException.class,
            refused -> assertThat(refused.problem().type()).isEqualTo(type));
    }

    @Test
    void theEleventhSearchOfAMinuteIsBusyAndCallsNobody() {
        for (int term = 0; term < 10; term++) {
            search("t" + term);
        }

        assertRefused(() -> search("eleventh"), ProblemType.BUSY);
        assertThat(apple.asked).hasSize(10);
        // An answer already held needs no turn.
        search("t0");
        assertThat(apple.asked).hasSize(10);
    }

    @Test
    void aSearchThatAppleDoesNotAnswerIsUnavailableAndGivesItsTurnBack() {
        apple.answer(new Exchange.TimedOut());
        assertRefused(() -> search("a"), ProblemType.SOURCE_UNAVAILABLE);

        apple.answer(StubApple.results());
        search("a");

        assertThat(apple.asked).hasSize(2);
    }

    @Test
    void onceClosedASearchSaysTheServiceIsStopping() {
        gate.close();

        assertRefused(() -> search("a"), ProblemType.SHUTTING_DOWN);
        assertThat(apple.asked).isEmpty();
    }

    @Test
    void anInterruptedSearchStopsAndKeepsTheInterrupt() {
        Thread.currentThread().interrupt();

        assertRefused(() -> search("a"), ProblemType.SHUTTING_DOWN);

        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void theAnswerIsGiven() {
        apple.answer(StubApple.results(StubApple.album(1, "One", "Ann")));

        searcher.requireAvailable();

        assertThat(searcher.search(MusicItem.Type.ALBUM, "one"))
            .extracting(found -> List.of(found.item().id(), found.name(), found.artist()))
            .containsExactly(List.of("1", "One", "Ann"));
    }
}
