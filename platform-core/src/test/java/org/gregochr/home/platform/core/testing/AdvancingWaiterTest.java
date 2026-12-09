package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.junit.jupiter.api.Test;

/** Tests the fixture, because every other test trusts it. */
class AdvancingWaiterTest {

    private final ManualClock clock = new ManualClock();
    private final AdvancingWaiter waiter = new AdvancingWaiter(clock);
    private final Condition condition = new ReentrantLock().newCondition();

    @Test
    void itMovesAClockWhoseTickerFollowsItToTheDeadlineAndReportsTheTimeRanOut() {
        Deadline deadline = Deadline.after(clock.ticker(), Duration.ofSeconds(5));

        assertThat(waiter.awaitUntil(condition, deadline)).isFalse();

        assertThat(clock.instant()).isEqualTo(ManualClock.DEFAULT_START.plusSeconds(5));
        assertThat(deadline.remainingNanos()).isZero();
    }

    @Test
    void itMovesAClockAndItsCoupledTickerTogether() {
        ManualTicker ticker = new ManualTicker();
        clock.coupleTicker(ticker);
        Deadline deadline = Deadline.after(ticker, Duration.ofSeconds(5));
        clock.jumpTo(clock.instant().plus(Duration.ofHours(1)));

        assertThat(waiter.awaitUntil(condition, deadline)).isFalse();

        assertThat(ticker.getAsLong()).isEqualTo(7_000_000_000L + Duration.ofSeconds(5).toNanos());
        assertThat(clock.instant()).isEqualTo(ManualClock.DEFAULT_START.plus(Duration.ofHours(1)).plusSeconds(5));
    }

    @Test
    void aDeadlineThatHasPassedMovesNothing() {
        Deadline deadline = Deadline.after(clock.ticker(), Duration.ZERO);

        assertThat(waiter.awaitUntil(condition, deadline)).isFalse();
        assertThat(waiter.awaitUntil(condition, Deadline.after(clock.ticker(), Duration.ofSeconds(-3)))).isFalse();

        assertThat(clock.instant()).isEqualTo(ManualClock.DEFAULT_START);
    }

    @Test
    void aDeadlineOneNanosecondAwayIsReached() {
        Deadline deadline = Deadline.after(clock.ticker(), Duration.ofNanos(1));

        assertThat(waiter.awaitUntil(condition, deadline)).isFalse();

        assertThat(clock.instant()).isEqualTo(ManualClock.DEFAULT_START.plusNanos(1));
    }

    @Test
    void aTickerThatTheClockDoesNotMoveIsRefusedRatherThanSpunOn() {
        ManualTicker unrelated = new ManualTicker();
        Deadline onUnrelated = Deadline.after(unrelated, Duration.ofSeconds(5));

        assertThatThrownBy(() -> waiter.awaitUntil(condition, onUnrelated)).isInstanceOf(AssertionError.class)
            .hasMessage("waiter cannot drive this deadline's ticker");
    }

    @Test
    void theSystemTickerAndASeparateTickerAreRefusedToo() {
        Deadline onSystem = Deadline.after(Ticker.system(), Duration.ofHours(1));
        ManualClock separate = new ManualClock();
        separate.tickWith(new ManualTicker());
        Deadline onSeparate = Deadline.after(separate.ticker(), Duration.ofSeconds(5));

        assertThatThrownBy(() -> waiter.awaitUntil(condition, onSystem)).isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> new AdvancingWaiter(separate).awaitUntil(condition, onSeparate))
            .isInstanceOf(AssertionError.class).hasMessageContaining("cannot drive");
    }
}
