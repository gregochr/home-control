package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Duration;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.Test;

class ExecutionContextTest {

    private static final ResourceId LOUNGE = QueueHarness.room("lounge");
    private static final Duration RUN = Duration.ofSeconds(30);
    private static final Duration FOREVER = Duration.ofSeconds(Long.MAX_VALUE / 2);

    private final ManualClock clock = new ManualClock();

    @Test
    void theTickerDecidesAndTheWallClockDoesNot() {
        ManualTicker ticker = new ManualTicker();
        ExecutionContext context = ExecutionContext.of("before", "target", LOUNGE, clock, ticker, RUN);

        clock.jumpTo(clock.instant().plus(Duration.ofHours(3)));
        assertThat(context.runDeadline().remaining()).isEqualTo(RUN);
        ticker.advance(Duration.ofSeconds(31));
        clock.jumpTo(clock.instant().minus(Duration.ofDays(1)));
        assertThat(context.runDeadline().remaining()).isEqualTo(Duration.ofSeconds(-1));
        assertThat(context.before()).isEqualTo("before");
        assertThat(context.target()).isEqualTo("target");
        assertThat(context.resource()).isEqualTo(LOUNGE);
        assertThat(context.clock()).isSameAs(clock);
    }

    @Test
    void theRunDeadlineIsTheFrozenTickOnTheContextsOwnTicker() {
        ManualTicker ticker = new ManualTicker();
        ExecutionContext context = ExecutionContext.of(null, null, LOUNGE, clock, ticker, RUN);

        Deadline deadline = context.runDeadline();

        assertThat(deadline.tick()).isEqualTo(context.deadlineTick());
        assertThat(deadline.remaining()).isEqualTo(RUN);
        ticker.advance(RUN.minusNanos(1));
        assertThat(deadline.hasPassed()).isFalse();
        assertThat(deadline.remainingNanos()).isEqualTo(1);
        ticker.advance(Duration.ofNanos(1));
        assertThat(deadline.hasPassed()).isTrue();
    }

    @Test
    void eachCallToRunDeadlineIsOnTheSameTickerSoTheyCanBeCompared() {
        ExecutionContext context = ExecutionContext.of(null, null, LOUNGE, clock, new ManualTicker(), RUN);

        Deadline first = context.runDeadline();
        Deadline second = context.runDeadline();

        assertThat(first.earlier(second)).isSameAs(first);
        assertThat(first.atMost(Duration.ofSeconds(5)).remaining()).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void aRunTimeBeyondTheRangeOfNanosecondsSaturatesEvenOnATickerNearTheTopOfTheRange() {
        ManualTicker ticker = new ManualTicker(Long.MAX_VALUE - 5);
        ExecutionContext never = ExecutionContext.of(null, null, LOUNGE, clock, ticker, FOREVER);
        ExecutionContext longAgo = ExecutionContext.of(null, null, LOUNGE, clock, ticker, FOREVER.negated());

        assertThat(never.runDeadline().remaining()).isGreaterThan(Duration.ofDays(365L * 100));
        assertThat(longAgo.runDeadline().remaining()).isLessThan(Duration.ofDays(-365L * 100));
    }

    @Test
    void everyRequiredPartIsNamedWhenMissing() {
        ManualTicker ticker = new ManualTicker();

        assertThatNullPointerException().isThrownBy(() -> new ExecutionContext(null, null, null, clock, ticker, 0L))
            .withMessage("resource");
        assertThatNullPointerException().isThrownBy(() -> new ExecutionContext(null, null, LOUNGE, null, ticker, 0L))
            .withMessage("clock");
        assertThatNullPointerException().isThrownBy(() -> new ExecutionContext(null, null, LOUNGE, clock, null, 0L))
            .withMessage("ticker");
        assertThatNullPointerException().isThrownBy(() -> ExecutionContext.of(null, null, LOUNGE, clock, null, RUN))
            .withMessage("ticker");
        assertThatNullPointerException().isThrownBy(() -> ExecutionContext.of(null, null, LOUNGE, clock, ticker,
            null)).withMessage("length");
    }

    @Test
    void theFactoryAddsTheRunTimeToTheTickersReadingNow() {
        ManualTicker ticker = new ManualTicker(1_000L);

        ExecutionContext context = ExecutionContext.of(null, null, LOUNGE, clock, ticker, RUN);

        assertThat(context.deadlineTick()).isEqualTo(1_000L + RUN.toNanos());
    }

    @Test
    void equalityIgnoresWhichTickerReadsTheDeadlineButNotTheTick() {
        ExecutionContext a = ExecutionContext.of("b", "t", LOUNGE, clock, new ManualTicker(5L), RUN);
        ExecutionContext sameOnAnotherTicker = ExecutionContext.of("b", "t", LOUNGE, clock, new ManualTicker(5L), RUN);
        ExecutionContext laterTick = ExecutionContext.of("b", "t", LOUNGE, clock, new ManualTicker(6L), RUN);

        assertThat(a).isEqualTo(sameOnAnotherTicker).hasSameHashCodeAs(sameOnAnotherTicker);
        assertThat(a).isNotEqualTo(laterTick).isNotEqualTo("not a context");
        assertThat(a.hashCode()).isNotEqualTo(laterTick.hashCode());
    }

    @Test
    void anyOneComponentThatDiffersMakesTwoContextsUnequal() {
        ManualTicker ticker = new ManualTicker(5L);
        ExecutionContext base = ExecutionContext.of("b", "t", LOUNGE, clock, ticker, RUN);

        assertThat(base).isEqualTo(base).isEqualTo(ExecutionContext.of("b", "t", LOUNGE, clock, ticker, RUN));
        assertThat(base).isNotEqualTo(ExecutionContext.of("other", "t", LOUNGE, clock, ticker, RUN));
        assertThat(base).isNotEqualTo(ExecutionContext.of("b", "other", LOUNGE, clock, ticker, RUN));
        assertThat(base).isNotEqualTo(ExecutionContext.of("b", "t", QueueHarness.room("kitchen"), clock, ticker,
            RUN));
        assertThat(base).isNotEqualTo(ExecutionContext.of("b", "t", LOUNGE, new ManualClock(), ticker, RUN));
        assertThat(base).isNotEqualTo(null);
        assertThat(ExecutionContext.of(null, null, LOUNGE, clock, ticker, RUN))
            .isEqualTo(ExecutionContext.of(null, null, LOUNGE, clock, ticker, RUN))
            .isNotEqualTo(base);
    }

    @Test
    void theLedgerIsAHandleLeftOutOfEquality() {
        ManualTicker ticker = new ManualTicker(5L);
        CommandLedger other = new QueuesLedger(new QueueHarness("lounge").queues);

        ExecutionContext plain = ExecutionContext.of("b", "t", LOUNGE, clock, ticker, RUN);
        ExecutionContext withLedger = ExecutionContext.of("b", "t", LOUNGE, clock, ticker, RUN, other);

        assertThat(withLedger.ledger()).isSameAs(other);
        assertThat(plain).isEqualTo(withLedger).hasSameHashCodeAs(withLedger);
    }

    @Test
    void aContextMadeWithoutQueuesCarriesTheLedgerThatThrows() {
        ManualTicker ticker = new ManualTicker();

        assertThat(ExecutionContext.of(null, null, LOUNGE, clock, ticker, RUN).ledger())
            .isSameAs(CommandLedger.unavailable());
        assertThat(new ExecutionContext(null, null, LOUNGE, clock, ticker, 0L).ledger())
            .isSameAs(CommandLedger.unavailable());
    }

    @Test
    void theFactoryWithALedgerDerivesTheSameDeadlineAsTheOneWithout() {
        ManualTicker ticker = new ManualTicker(1_000L);

        ExecutionContext context = ExecutionContext.of(null, null, LOUNGE, clock, ticker, RUN,
            CommandLedger.unavailable());

        assertThat(context.deadlineTick()).isEqualTo(1_000L + RUN.toNanos());
    }

    @Test
    void aMissingLedgerIsNamed() {
        ManualTicker ticker = new ManualTicker();

        assertThatNullPointerException().isThrownBy(() -> new ExecutionContext(null, null, LOUNGE, clock, ticker, 0L,
            null)).withMessage("ledger");
        assertThatNullPointerException().isThrownBy(() -> ExecutionContext.of(null, null, LOUNGE, clock, ticker, RUN,
            null)).withMessage("ledger");
    }
}
