package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** {@link BridgeLimiter#quiet()} is read from the scheduler's shared thread, so it must never wait for the lock. */
class BridgeLimiterQuietTest {

    private final ManualClock clock = new ManualClock();
    private final CountDownLatch holding = new CountDownLatch(1);
    private final CountDownLatch go = new CountDownLatch(1);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /** A waiter that stays inside the limiter's lock, as a caller does between checking and waiting. */
    private final Waiter holdingTheLock = (condition, deadline) -> {
        holding.countDown();
        go.await();
        return true;
    };

    @AfterEach
    void stop() {
        go.countDown();
        executor.shutdownNow();
    }

    @Test
    void quietAnswersWhileAnotherThreadHoldsTheLimitersLock() throws Exception {
        BridgeLimiter limiter = BridgeLimiter.standard(clock.ticker(), holdingTheLock);
        Deadline far = Deadline.after(clock.ticker(), Duration.ofDays(3000));
        assertThat(limiter.acquire(CallClass.GROUP, far)).isTrue();
        Future<Boolean> second = executor.submit(() -> limiter.acquire(CallClass.GROUP, far));
        assertThat(holding.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();

        Future<Boolean> quiet = executor.submit(limiter::quiet);

        assertThat(quiet.get(TestPatience.SECONDS, TimeUnit.SECONDS)).as("a caller waits in the line").isFalse();
        clock.advance(Duration.ofSeconds(1));
        go.countDown();
        assertThat(second.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        assertThat(limiter.quiet()).isTrue();
    }
}
