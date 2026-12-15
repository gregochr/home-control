package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.junit.jupiter.api.Test;

/** Tests the fixture, because every other test trusts it. */
class ParkingWaiterTest {

    private final ManualClock clock = new ManualClock();
    private final ParkingWaiter waiter = new ParkingWaiter(clock);
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition condition = lock.newCondition();

    private boolean await(ParkingWaiter parking, Deadline deadline) throws InterruptedException {
        lock.lock();
        try {
            return parking.awaitUntil(condition, deadline);
        } finally {
            lock.unlock();
        }
    }

    @Test
    void aWaitOnAClockThatItsTickerFollowsIsRecordedAsTheDeadlineAndAsTheWallClockMomentItStandsFor()
            throws Exception {
        Instant until = clock.instant().plusSeconds(5);
        Deadline deadline = Deadline.after(clock.followingTicker(), Duration.ofSeconds(5));

        await(waiter, deadline);

        assertThat(waiter.deadlines()).containsExactly(deadline);
        assertThat(waiter.untils()).containsExactly(until);
        assertThat(waiter.entries()).isEqualTo(1);
        waiter.awaitUntilRecorded(until);
        waiter.awaitEntries(1);
        waiter.awaitParked(1);
    }

    @Test
    void theMomentOfAFollowingDeadlineIsItsOwnAndDoesNotDependOnWhereTheClockIsNow() throws Exception {
        Instant until = clock.instant().plusSeconds(5);
        Deadline deadline = Deadline.after(clock.followingTicker(), Duration.ofSeconds(5));
        clock.advance(Duration.ofSeconds(2));

        await(waiter, deadline);

        assertThat(waiter.untils()).containsExactly(until);
    }

    @Test
    void aWaitOnATickerOfItsOwnIsRecordedAsTheClocksNowPlusTheTimeLeft() throws Exception {
        ManualTicker ticker = new ManualTicker();
        clock.coupleTicker(ticker);
        Deadline deadline = Deadline.after(ticker, Duration.ofSeconds(5));
        clock.jumpTo(clock.instant().plus(Duration.ofHours(1)));

        await(waiter, deadline);

        assertThat(waiter.untils()).containsExactly(ManualClock.DEFAULT_START.plus(Duration.ofHours(1)).plusSeconds(5));
        assertThat(waiter.deadlines()).containsExactly(deadline);
    }

    @Test
    void aWaitOnASeparateTickerIsRecordedTheSameWay() throws Exception {
        ManualClock separate = new ManualClock();
        ManualTicker own = new ManualTicker();
        separate.tickWith(own);
        ParkingWaiter parking = new ParkingWaiter(separate);

        await(parking, Deadline.after(own, Duration.ofSeconds(2)));

        assertThat(parking.untils()).containsExactly(ManualClock.DEFAULT_START.plusSeconds(2));
    }

    @Test
    void aWaitThatBeginsAgainForTheSameDeadlineOnTheSameThreadIsRecordedOnce() throws Exception {
        Deadline deadline = Deadline.after(clock.followingTicker(), Duration.ofSeconds(5));
        Deadline same = Deadline.after(clock.followingTicker(), Duration.ofSeconds(5));
        Deadline other = Deadline.after(clock.followingTicker(), Duration.ofSeconds(6));

        await(waiter, deadline);
        await(waiter, deadline);
        await(waiter, same);
        assertThat(waiter.deadlines()).containsExactly(deadline);
        await(waiter, other);
        await(waiter, deadline);

        assertThat(waiter.deadlines()).containsExactly(deadline, other, deadline);
        assertThat(waiter.untils()).hasSize(3);
    }

    @Test
    void theSameDeadlineOnAnotherThreadIsAnotherWait() throws Exception {
        Deadline deadline = Deadline.after(clock.followingTicker(), Duration.ofSeconds(5));
        await(waiter, deadline);

        Thread other = Thread.ofVirtual().start(() -> {
            try {
                await(waiter, deadline);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        Bounded.join(other);

        assertThat(waiter.deadlines()).containsExactly(deadline, deadline);
        assertThat(waiter.entries()).isEqualTo(2);
    }

    @Test
    void aWaitReportsTheTimeRanOutOnceTheDeadlineHasPassedAndNotBefore() throws Exception {
        Deadline deadline = Deadline.after(clock.followingTicker(), Duration.ofSeconds(5));

        assertThat(await(waiter, deadline)).isTrue();
        clock.advance(Duration.ofSeconds(5).minusNanos(1));
        assertThat(await(waiter, deadline)).isTrue();
        clock.advance(Duration.ofNanos(1));
        assertThat(await(waiter, deadline)).isFalse();
    }

    @Test
    void aStepOfTheWallClockDoesNotEndAWaitOnACoupledTicker() throws Exception {
        ManualTicker ticker = new ManualTicker();
        clock.coupleTicker(ticker);
        Deadline deadline = Deadline.after(ticker, Duration.ofSeconds(5));

        clock.jumpTo(clock.instant().plus(Duration.ofHours(1)));
        assertThat(await(waiter, deadline)).isTrue();
        clock.advance(Duration.ofSeconds(5));
        assertThat(await(waiter, deadline)).isFalse();
    }

    @Test
    void aWaitOnATickerThatHasNothingToDoWithTheClockIsRefusedAndRecordsNothing() {
        Deadline onSystem = Deadline.after(Ticker.system(), Duration.ofHours(1));
        Deadline onStandalone = Deadline.after(new ManualTicker(), Duration.ofSeconds(5));

        assertThatThrownBy(() -> await(waiter, onSystem)).isInstanceOf(AssertionError.class)
            .hasMessageContaining("nothing to do with the clock");
        assertThatThrownBy(() -> await(waiter, onStandalone)).isInstanceOf(AssertionError.class);

        assertThat(waiter.entries()).isZero();
        assertThat(waiter.deadlines()).isEmpty();
    }

    @Test
    void twoWallClockDeadlinesOnTheSameClockCanBeComparedLikeInProduction() {
        Deadline soon = Deadline.after(clock.followingTicker(), Duration.ofSeconds(1));
        Deadline later = Deadline.after(clock.followingTicker(), Duration.ofSeconds(2));

        assertThat(soon.earlier(later)).isSameAs(soon);
        assertThat(later.earlier(soon)).isSameAs(soon);
    }

    @Test
    void theNextWaitCanBeMadeToFailOnce() throws Exception {
        Deadline deadline = Deadline.after(clock.followingTicker(), Duration.ofSeconds(5));
        waiter.failNextWait(new IllegalStateException("the waiter broke"));

        assertThatIllegalStateException().isThrownBy(() -> await(waiter, deadline)).withMessage("the waiter broke");
        assertThat(waiter.entries()).isZero();
        assertThat(await(waiter, deadline)).isTrue();
        assertThat(waiter.entries()).isEqualTo(1);
    }
}
