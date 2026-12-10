package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/** {@link Stubborn#spinUntil} ignores interrupts until released, and then hands the flag back. */
class StubbornTest {

    private static final long SECONDS = TestPatience.SECONDS;

    private final AtomicBoolean release = new AtomicBoolean();
    private final AtomicBoolean flagOnExit = new AtomicBoolean();
    private final AtomicReference<CountDownLatch> polls = new AtomicReference<>(new CountDownLatch(1));

    /** Starts a thread that spins until released, counting each look at the release on the current latch. */
    private Thread spinner() {
        Thread spinner = new Thread(() -> {
            Stubborn.spinUntil(() -> {
                polls.get().countDown();
                return release.get();
            });
            flagOnExit.set(Thread.currentThread().isInterrupted());
        });
        spinner.start();
        return spinner;
    }

    @Test
    void returnsAtOnceWhenAlreadyReleased() {
        Stubborn.spinUntil(() -> true);

        assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }

    @Test
    void staysUntilReleasedThroughInterruptsThenReturnsWithTheFlagSet() throws Exception {
        Thread spinner = spinner();
        assertThat(polls.get().await(SECONDS, TimeUnit.SECONDS)).isTrue();
        spinner.interrupt();
        CountDownLatch afterTheInterrupt = new CountDownLatch(2);
        polls.set(afterTheInterrupt);

        // Two looks after the interrupt: the thread went round the loop again, so it took the flag in between.
        assertThat(afterTheInterrupt.await(SECONDS, TimeUnit.SECONDS)).as("it keeps polling").isTrue();
        assertThat(spinner.isAlive()).isTrue();
        release.set(true);
        spinner.join(TimeUnit.SECONDS.toMillis(SECONDS));
        assertThat(spinner.isAlive()).isFalse();
        assertThat(flagOnExit.get()).as("the interrupt is handed back").isTrue();
    }

    @Test
    void leavesTheFlagClearWhenNeverInterrupted() throws Exception {
        Thread spinner = spinner();
        assertThat(polls.get().await(SECONDS, TimeUnit.SECONDS)).isTrue();

        release.set(true);
        spinner.join(TimeUnit.SECONDS.toMillis(SECONDS));

        assertThat(spinner.isAlive()).isFalse();
        assertThat(flagOnExit.get()).isFalse();
    }
}
