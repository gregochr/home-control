package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Condition;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The limiter spaces calls on the monotonic ticker. Each test steps the wall clock by an hour, forwards or backwards,
 * while a caller waits for its turn, with a ticker coupled to the clock (it moves with {@code advance} and not with
 * {@code jumpTo}), and checks the spacing and the exclusive deadline to the nanosecond.
 */
class BridgeLimiterWallClockStepTest {

    private static final Duration SECOND = Duration.ofSeconds(1);
    private static final Duration HOUR = Duration.ofHours(1);

    private final ManualClock clock = new ManualClock();
    private ManualTicker ticker = new ManualTicker();

    /** A waiter that steps the wall clock the first time it is asked to wait, then runs the ticker to the wake-up. */
    private final class SteppingWaiter implements Waiter {

        private final Duration step;
        private final AtomicBoolean stepped = new AtomicBoolean();

        SteppingWaiter(Duration step) {
            this.step = step;
        }

        @Override
        public boolean awaitUntil(Condition condition, Deadline deadline) {
            if (stepped.compareAndSet(false, true)) {
                clock.jumpTo(clock.instant().plus(step));
            }
            long left = deadline.remainingNanos();
            if (left > 0) {
                clock.advance(Duration.ofNanos(left));
            }
            return false;
        }
    }

    static Stream<Duration> steps() {
        return Stream.of(HOUR, HOUR.negated());
    }

    /** Couples the current ticker to the clock and makes the bridge's real limiter on it. */
    private BridgeLimiter standard(Waiter waiter) {
        clock.coupleTicker(ticker);
        return BridgeLimiter.standard(clock.ticker(), waiter);
    }

    private Deadline at(long tick) {
        return Deadline.at(clock.ticker(), tick);
    }

    private Deadline far() {
        return Deadline.after(clock.ticker(), Duration.ofDays(1));
    }

    @ParameterizedTest
    @MethodSource("steps")
    void theSpacingBetweenTwoGroupCallsIsOneSecondOfTickerWhateverTheWallClockDid(Duration step) throws Exception {
        BridgeLimiter limiter = standard(new SteppingWaiter(step));
        assertThat(limiter.acquire(CallClass.GROUP, far())).isTrue();
        long first = ticker.getAsLong();

        assertThat(limiter.acquire(CallClass.GROUP, far())).isTrue();

        assertThat(ticker.getAsLong() - first).isEqualTo(SECOND.toNanos());
    }

    @ParameterizedTest
    @MethodSource("steps")
    void theSpacingAfterALightCallIsOneHundredMillisecondsOfTickerWhateverTheWallClockDid(Duration step)
            throws Exception {
        BridgeLimiter limiter = standard(new SteppingWaiter(step));
        assertThat(limiter.acquire(CallClass.LIGHT, far())).isTrue();
        long first = ticker.getAsLong();

        assertThat(limiter.acquire(CallClass.GROUP, far())).isTrue();

        assertThat(ticker.getAsLong() - first).isEqualTo(Duration.ofMillis(100).toNanos());
    }

    @ParameterizedTest
    @MethodSource("steps")
    void aDeadlineExactlyWhenTheTurnComesFailsBecauseTheDeadlineIsExclusive(Duration step) throws Exception {
        BridgeLimiter limiter = standard(new SteppingWaiter(step));
        assertThat(limiter.acquire(CallClass.GROUP, far())).isTrue();
        long turn = ticker.getAsLong() + SECOND.toNanos();

        assertThat(limiter.acquire(CallClass.GROUP, at(turn))).isFalse();

        assertThat(ticker.getAsLong()).as("it waited exactly until its deadline").isEqualTo(turn);
    }

    @ParameterizedTest
    @MethodSource("steps")
    void aDeadlineOneNanosecondAfterTheTurnComesIsGrantedAtTheTurn(Duration step) throws Exception {
        BridgeLimiter limiter = standard(new SteppingWaiter(step));
        assertThat(limiter.acquire(CallClass.GROUP, far())).isTrue();
        long turn = ticker.getAsLong() + SECOND.toNanos();

        assertThat(limiter.acquire(CallClass.GROUP, at(turn + 1))).isTrue();

        assertThat(ticker.getAsLong()).as("it was granted at its turn, not at its deadline").isEqualTo(turn);
    }

    @ParameterizedTest
    @MethodSource("steps")
    void aDeadlineOneNanosecondBeforeTheTurnFailsAtItsDeadline(Duration step) throws Exception {
        BridgeLimiter limiter = standard(new SteppingWaiter(step));
        assertThat(limiter.acquire(CallClass.GROUP, far())).isTrue();
        long turn = ticker.getAsLong() + SECOND.toNanos();

        assertThat(limiter.acquire(CallClass.GROUP, at(turn - 1))).isFalse();

        assertThat(ticker.getAsLong()).isEqualTo(turn - 1);
    }

    @Test
    void aLimiterThatIsIdleWhenItIsMadeGrantsAtOnceOnATickerThatReadsNegative() throws Exception {
        ticker = new ManualTicker(-5_000_000_000L);
        Waiter neverWaits = (condition, deadline) -> {
            throw new AssertionError("an idle limiter does not wait");
        };
        BridgeLimiter limiter = standard(neverWaits);

        assertThat(limiter.acquire(CallClass.GROUP, far())).isTrue();
    }

    @Test
    void theSpacingHoldsWhereTheTickerWrapsAroundTheEndOfItsRange() throws Exception {
        ticker = new ManualTicker(Long.MAX_VALUE - 150_000_000L);
        BridgeLimiter limiter = standard(new SteppingWaiter(Duration.ZERO));
        assertThat(limiter.acquire(CallClass.LIGHT, far())).isTrue();
        long first = ticker.getAsLong();

        assertThat(limiter.acquire(CallClass.LIGHT, far())).isTrue();
        assertThat(limiter.acquire(CallClass.LIGHT, far())).isTrue();

        assertThat(ticker.getAsLong() - first).as("200 ms, across the wrap").isEqualTo(200_000_000L);
        assertThat(ticker.getAsLong()).as("the reading did wrap").isNegative();
    }

    @Test
    void aDeadlineOnAnotherTickerIsRefused() {
        BridgeLimiter limiter = standard(new SteppingWaiter(Duration.ZERO));
        Deadline elsewhere = Deadline.after(new ManualTicker(), SECOND);

        assertThatIllegalArgumentException().isThrownBy(() -> limiter.acquire(CallClass.GROUP, elsewhere))
            .withMessage("The deadline is not on the ticker the limiter uses");
    }

    @Test
    void aLimiterIsOnItsOwnTickerAndOnNoOther() {
        BridgeLimiter limiter = standard(new SteppingWaiter(Duration.ZERO));

        assertThat(limiter.isOn(clock.ticker())).isTrue();
        assertThat(limiter.isOn(new ManualTicker(ticker.getAsLong()))).as("equal readings are not the same ticker")
            .isFalse();
    }
}
