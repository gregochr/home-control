package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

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
    void aReadIsNotCountedUntilItsValueHasBeenSampled() {
        PolledTicker ticker = new PolledTicker();
        AtomicLong countSeenWhileParked = new AtomicLong(-1);
        ticker.beforeCounted(() -> countSeenWhileParked.set(ticker.reads()));

        ticker.getAsLong();

        assertThat(countSeenWhileParked).as("the count when the sample was taken but the read not yet counted")
            .hasValue(0);
        assertThat(ticker.reads()).isEqualTo(1);
    }

    @Test
    void aReadParkedBetweenSamplingAndCountingDoesNotLetAWaiterThinkItWasSeen() throws Exception {
        PolledTicker ticker = new PolledTicker();
        CountDownLatch parked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ticker.beforeCounted(() -> {
            parked.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        Thread reader = Thread.ofVirtual().start(ticker::getAsLong);
        assertThat(parked.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();

        assertThat(ticker.reads()).as("the parked read is not counted").isZero();
        release.countDown();
        Bounded.join(reader);

        assertThat(ticker.reads()).isEqualTo(1);
    }

    @Test
    void awaitReadsReturnsAtOnceWhenTheWatchedThreadHasStopped() {
        PolledTicker ticker = new PolledTicker();
        AtomicBoolean stopped = new AtomicBoolean(true);

        ticker.awaitReads(1_000_000, stopped::get);

        assertThat(ticker.reads()).isZero();
    }
}
