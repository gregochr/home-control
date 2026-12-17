package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A turn whose call is never made can be given back, but only while no one has taken a turn since. */
class BridgeLimiterRefundTest {

    private final ManualClock clock = new ManualClock();
    private final ParkingWaiter waiter = new ParkingWaiter(clock);
    private final BridgeLimiter limiter = BridgeLimiter.standard(clock.ticker(), waiter);
    private final Deadline far = Deadline.after(clock.ticker(), Duration.ofDays(3000));
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void stop() {
        executor.shutdownNow();
    }

    private Future<Boolean> acquireOnAnotherThread() {
        return executor.submit(() -> limiter.acquire(CallClass.GROUP, far));
    }

    @Test
    void aRefundedTurnLeavesTheNextCallerNoWait() throws Exception {
        BridgeLimiter.Turn turn = limiter.acquireTurn(CallClass.GROUP, far).orElseThrow();

        limiter.refund(turn);

        assertThat(acquireOnAnotherThread().get(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        assertThat(waiter.entries()).as("no spacing to wait out").isZero();
    }

    @Test
    void withoutARefundTheNextCallerWaitsOutTheSpacing() throws Exception {
        limiter.acquireTurn(CallClass.GROUP, far).orElseThrow();

        Future<Boolean> second = acquireOnAnotherThread();
        waiter.awaitEntries(1);
        clock.advance(Duration.ofSeconds(1));

        assertThat(second.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void aRefundWakesACallerThatIsWaitingForTheSpacing() throws Exception {
        BridgeLimiter.Turn turn = limiter.acquireTurn(CallClass.GROUP, far).orElseThrow();
        Future<Boolean> second = acquireOnAnotherThread();
        waiter.awaitEntries(1);

        limiter.refund(turn);

        assertThat(second.get(TestPatience.SECONDS, TimeUnit.SECONDS)).as("granted with no clock advance").isTrue();
    }

    @Test
    void aTurnFollowedByAnotherIsSpentAndItsRefundChangesNothing() throws Exception {
        BridgeLimiter.Turn first = limiter.acquireTurn(CallClass.GROUP, far).orElseThrow();
        clock.advance(Duration.ofSeconds(1));
        Optional<BridgeLimiter.Turn> second = limiter.acquireTurn(CallClass.GROUP, far);
        assertThat(second).isPresent();

        limiter.refund(first);

        Future<Boolean> third = acquireOnAnotherThread();
        waiter.awaitEntries(1);
        assertThat(third.isDone()).as("the second turn's spacing still holds").isFalse();
        clock.advance(Duration.ofSeconds(1));
        assertThat(third.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void aTurnReportsWhatItMovedAndWhatItWasBefore() throws Exception {
        BridgeLimiter.Turn turn = limiter.acquireTurn(CallClass.GROUP, far).orElseThrow();

        assertThat(turn.next() - turn.previous()).isEqualTo(Duration.ofSeconds(1).toNanos());
    }

    @Test
    void aCallerThatGivesUpTakesNoTurn() throws Exception {
        limiter.acquireTurn(CallClass.GROUP, far).orElseThrow();

        assertThat(limiter.acquireTurn(CallClass.GROUP, Deadline.after(clock.ticker(), Duration.ZERO))).isEmpty();
    }
}
