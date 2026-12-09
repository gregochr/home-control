package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Ticker;
import org.junit.jupiter.api.Test;

/** Tests the fixture, because every other test trusts it: the three modes of a manual clock's ticker. */
class ManualClockTest {

    private static final Duration FIVE = Duration.ofSeconds(5);

    private final ManualClock clock = new ManualClock();

    @Test
    void byDefaultTheTickerFollowsTheClockBothWays() {
        LongSupplier ticker = clock.ticker();
        long start = ticker.getAsLong();

        clock.advance(FIVE);
        assertThat(ticker.getAsLong() - start).isEqualTo(FIVE.toNanos());
        clock.jumpTo(clock.instant().minus(Duration.ofHours(1)));
        assertThat(ticker.getAsLong() - start).isEqualTo(FIVE.toNanos() - Duration.ofHours(1).toNanos());
        assertThat(clock.tickerFollowsClock()).isTrue();
        assertThat(clock.coupledTick()).isEmpty();
    }

    @Test
    void theTickerIsOneInstanceSoDeadlinesOnItCanBeCompared() {
        assertThat(clock.ticker()).isSameAs(clock.ticker());
    }

    @Test
    void aFollowingTickerReadsTheEpochNanosOfTheClock() {
        assertThat(clock.ticker().getAsLong()).isEqualTo(Ticker.forClock(clock).getAsLong());
        assertThat(Instant.EPOCH.plusNanos(clock.ticker().getAsLong())).isEqualTo(clock.instant());
    }

    @Test
    void aSeparateTickerIsNotMovedByAdvanceAndIsReadByTickersTakenEarlier() {
        LongSupplier earlier = clock.ticker();
        ManualTicker own = new ManualTicker();
        clock.tickWith(own);

        clock.advance(FIVE);

        assertThat(earlier.getAsLong()).isEqualTo(own.getAsLong()).isEqualTo(7_000_000_000L);
        own.advance(Duration.ofSeconds(1));
        assertThat(clock.ticker().getAsLong()).isEqualTo(8_000_000_000L);
        assertThat(clock.tickerFollowsClock()).isFalse();
        assertThat(clock.coupledTick()).isEmpty();
    }

    @Test
    void aCoupledTickerStartsWhereItWasAndMovesWithAdvance() {
        ManualTicker ticker = new ManualTicker(1_000);
        ticker.advance(Duration.ofNanos(500));
        clock.coupleTicker(ticker);
        Instant start = clock.instant();

        assertThat(ticker.getAsLong()).isEqualTo(1_500);
        clock.advance(FIVE);

        assertThat(ticker.getAsLong()).isEqualTo(1_500 + FIVE.toNanos());
        assertThat(clock.ticker().getAsLong()).isEqualTo(ticker.getAsLong());
        assertThat(clock.coupledTick()).hasValue(ticker.getAsLong());
        assertThat(clock.instant()).isEqualTo(start.plus(FIVE));
        assertThat(clock.tickerFollowsClock()).isFalse();
    }

    @Test
    void aStepOfTheWallClockMovesOnlyTheWallClockWhenTheTickerIsCoupled() {
        ManualTicker ticker = new ManualTicker();
        clock.coupleTicker(ticker);
        Instant start = clock.instant();

        clock.jumpTo(start.plus(Duration.ofHours(1)));
        assertThat(clock.instant()).isEqualTo(start.plus(Duration.ofHours(1)));
        assertThat(ticker.getAsLong()).isEqualTo(7_000_000_000L);
        clock.jumpTo(start.minus(Duration.ofDays(1)));
        assertThat(ticker.getAsLong()).isEqualTo(7_000_000_000L);

        clock.advance(Duration.ofSeconds(2));
        assertThat(clock.instant()).isEqualTo(start.minus(Duration.ofDays(1)).plusSeconds(2));
        assertThat(ticker.getAsLong()).isEqualTo(9_000_000_000L);
    }

    @Test
    void anAdvanceThatIsRefusedMovesNeitherTheClockNorTheTicker() {
        ManualTicker ticker = new ManualTicker();
        clock.coupleTicker(ticker);

        assertThatIllegalArgumentException().isThrownBy(() -> clock.advance(Duration.ofNanos(-1)));

        assertThat(clock.instant()).isEqualTo(ManualClock.DEFAULT_START);
        assertThat(ticker.getAsLong()).isEqualTo(7_000_000_000L);
    }

    @Test
    void theBeforeAdvanceHookSeesTheClockAndTheCoupledTickerBothUnmoved() {
        ManualTicker ticker = new ManualTicker();
        clock.coupleTicker(ticker);
        List<String> seen = new ArrayList<>();
        clock.beforeNextAdvance(() -> seen.add(clock.instant() + "/" + ticker.getAsLong()));

        clock.advance(FIVE);

        assertThat(seen).containsExactly(ManualClock.DEFAULT_START + "/7000000000");
        assertThat(ticker.getAsLong()).isEqualTo(7_000_000_000L + FIVE.toNanos());
    }

    @Test
    void aTickerDrivenByAClockCannotBeAdvancedOnItsOwn() {
        ManualTicker ticker = new ManualTicker();
        clock.coupleTicker(ticker);

        assertThatIllegalStateException().isThrownBy(() -> ticker.advance(FIVE)).withMessageContaining("driven");
    }

    @Test
    void theModesExcludeEachOther() {
        ManualClock coupledAlready = new ManualClock();
        coupledAlready.coupleTicker(new ManualTicker());
        ManualClock separateAlready = new ManualClock();
        separateAlready.tickWith(new ManualTicker());

        assertThatIllegalStateException().isThrownBy(() -> coupledAlready.coupleTicker(new ManualTicker()));
        assertThatIllegalStateException().isThrownBy(() -> coupledAlready.tickWith(new ManualTicker()));
        assertThatIllegalStateException().isThrownBy(() -> separateAlready.coupleTicker(new ManualTicker()));
    }

    @Test
    void advancesFromSeveralThreadsLoseNeitherTheClockNorTheTicker() throws Exception {
        ManualTicker ticker = new ManualTicker(0);
        clock.coupleTicker(ticker);
        int threads = 4;
        int each = 2_000;
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> done = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                done.add(pool.submit(() -> {
                    for (int j = 0; j < each; j++) {
                        clock.advance(Duration.ofNanos(3));
                    }
                }));
            }
            for (Future<?> future : done) {
                future.get();
            }
        }

        long total = 3L * threads * each;
        assertThat(ticker.getAsLong()).isEqualTo(total);
        assertThat(Duration.between(ManualClock.DEFAULT_START, clock.instant())).isEqualTo(Duration.ofNanos(total));
    }
}
