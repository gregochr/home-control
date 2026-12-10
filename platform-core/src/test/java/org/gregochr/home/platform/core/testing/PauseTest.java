package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.junit.jupiter.api.Test;

/** {@link Pause#until} parks for the time left, and not at all when none is. */
class PauseTest {

    @Test
    void aPassedDeadlineLeavesTheInterruptFlagAlone() {
        Thread.currentThread().interrupt();
        try {
            Pause.until(Deadline.after(Ticker.system(), Duration.ofSeconds(-1)));

            assertThat(Thread.currentThread().isInterrupted()).as("the flag is untouched").isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void anInterruptEndsTheWaitAndLeavesTheFlagSet() {
        Thread.currentThread().interrupt();
        try {
            long start = Ticker.system().getAsLong();

            Pause.until(Deadline.after(Ticker.system(), TestPatience.PATIENCE.multipliedBy(2)));

            assertThat(Ticker.system().getAsLong() - start).as("returned at the interrupt, not the deadline")
                .isLessThan(TestPatience.PATIENCE.toNanos());
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void aLongDeadlineKeepsTheThreadParkedUntilItIsUnparked() throws Exception {
        Thread waiter = new Thread(() -> Pause.until(Deadline.after(Ticker.system(), TestPatience.PATIENCE)));
        waiter.start();
        Deadline limit = Deadline.after(Ticker.system(), TestPatience.PATIENCE);
        while (waiter.getState() != Thread.State.TIMED_WAITING && !limit.hasPassed()) {
            Thread.yield();
        }

        assertThat(waiter.getState()).as("parked, with a time limit").isEqualTo(Thread.State.TIMED_WAITING);
        LockSupport.unpark(waiter);
        waiter.join(TimeUnit.SECONDS.toMillis(TestPatience.SECONDS));
        assertThat(waiter.isAlive()).isFalse();
    }
}
