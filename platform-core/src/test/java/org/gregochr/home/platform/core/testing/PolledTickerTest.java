package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

class PolledTickerTest {

    @Test
    void itStandsStillUntilAdvancedAndCountsEveryRead() {
        PolledTicker ticker = new PolledTicker();
        long first = ticker.getAsLong();

        assertThat(ticker.getAsLong()).isEqualTo(first);
        ticker.advance(Duration.ofNanos(5));

        assertThat(ticker.getAsLong()).isEqualTo(first + 5);
        assertThat(ticker.reads()).isEqualTo(3);
    }

    @Test
    void withAStepEveryReadMovesItByTheStep() {
        PolledTicker ticker = new PolledTicker(Duration.ofMillis(100));
        long first = ticker.getAsLong();

        assertThat(ticker.getAsLong() - first).isEqualTo(Duration.ofMillis(100).toNanos());
        assertThat(ticker.reads()).isEqualTo(2);
    }

    @Test
    void itNeverRunsBackwards() {
        PolledTicker ticker = new PolledTicker();

        assertThatIllegalArgumentException().isThrownBy(() -> ticker.advance(Duration.ofNanos(-1)));
    }

    @Test
    void awaitReadsReturnsOnceThatManyFurtherReadsHaveHappened() {
        PolledTicker ticker = new PolledTicker();
        AtomicBoolean stop = new AtomicBoolean();
        Thread reader = Thread.ofVirtual().start(() -> {
            while (!stop.get()) {
                ticker.getAsLong();
                Thread.onSpinWait();
            }
        });
        long before = ticker.reads();

        ticker.awaitReads(10, () -> false);

        assertThat(ticker.reads()).isGreaterThanOrEqualTo(before + 10);
        stop.set(true);
        reader.interrupt();
    }

    @Test
    void awaitReadsReturnsAtOnceWhenTheWatchedThreadHasStopped() {
        PolledTicker ticker = new PolledTicker();
        AtomicBoolean stopped = new AtomicBoolean(true);

        ticker.awaitReads(1_000_000, stopped::get);

        assertThat(ticker.reads()).isZero();
    }
}
