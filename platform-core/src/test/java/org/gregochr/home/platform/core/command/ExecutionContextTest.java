package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Duration;
import java.time.Instant;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.Test;

class ExecutionContextTest {

    private static final ResourceId LOUNGE = QueueHarness.room("lounge");

    private final ManualClock clock = new ManualClock();

    @Test
    void theShortConstructorMeasuresTheDeadlineOnTheTickerThatGoesWithTheClock() {
        ExecutionContext context = new ExecutionContext("before", "target", LOUNGE, clock,
            clock.instant().plusSeconds(30));

        assertThat(context.remaining()).isEqualTo(Duration.ofSeconds(30));
        clock.advance(Duration.ofSeconds(12));
        assertThat(context.remaining()).isEqualTo(Duration.ofSeconds(18));
        clock.advance(Duration.ofSeconds(19));
        assertThat(context.remaining()).isEqualTo(Duration.ofSeconds(-1));
        assertThat(context.before()).isEqualTo("before");
        assertThat(context.target()).isEqualTo("target");
        assertThat(context.deadline()).isEqualTo(ManualClock.DEFAULT_START.plusSeconds(30));
    }

    @Test
    void anExplicitTickerDecidesAndTheWallClockDoesNot() {
        ManualTicker ticker = new ManualTicker();
        ExecutionContext context = new ExecutionContext(null, null, LOUNGE, clock, clock.instant().plusSeconds(30),
            ticker, ticker.getAsLong() + Duration.ofSeconds(30).toNanos());

        clock.jumpTo(clock.instant().plus(Duration.ofHours(3)));
        assertThat(context.remaining()).isEqualTo(Duration.ofSeconds(30));
        ticker.advance(Duration.ofSeconds(31));
        clock.jumpTo(clock.instant().minus(Duration.ofDays(1)));
        assertThat(context.remaining()).isEqualTo(Duration.ofSeconds(-1));
    }

    @Test
    void theRunDeadlineIsTheFrozenTickOnTheContextsOwnTicker() {
        ManualTicker ticker = new ManualTicker();
        ExecutionContext context = ExecutionContext.of(null, null, LOUNGE, clock, clock.instant().plusSeconds(30),
            ticker);

        Deadline deadline = context.runDeadline();

        assertThat(deadline.tick()).isEqualTo(context.deadlineTick());
        assertThat(deadline.remaining()).isEqualTo(Duration.ofSeconds(30));
        ticker.advance(Duration.ofSeconds(30).minusNanos(1));
        assertThat(deadline.hasPassed()).isFalse();
        assertThat(deadline.remainingNanos()).isEqualTo(1);
        ticker.advance(Duration.ofNanos(1));
        assertThat(deadline.hasPassed()).isTrue();
    }

    @Test
    void theRunDeadlineIgnoresAStepOfTheWallClockAndAgreesWithRemaining() {
        ManualTicker ticker = new ManualTicker();
        ExecutionContext context = ExecutionContext.of(null, null, LOUNGE, clock, clock.instant().plusSeconds(30),
            ticker);

        clock.jumpTo(clock.instant().plus(Duration.ofHours(1)));
        assertThat(context.runDeadline().remaining()).isEqualTo(Duration.ofSeconds(30)).isEqualTo(context.remaining());
        clock.jumpTo(clock.instant().minus(Duration.ofDays(2)));
        ticker.advance(Duration.ofSeconds(12));
        assertThat(context.runDeadline().remaining()).isEqualTo(Duration.ofSeconds(18)).isEqualTo(context.remaining());
    }

    @Test
    void eachCallToRunDeadlineIsOnTheSameTickerSoTheyCanBeCompared() {
        ExecutionContext context = new ExecutionContext(null, null, LOUNGE, clock, clock.instant().plusSeconds(30));

        Deadline first = context.runDeadline();
        Deadline second = context.runDeadline();

        assertThat(first.earlier(second)).isSameAs(first);
        assertThat(first.atMost(Duration.ofSeconds(5)).remaining()).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void aDeadlineBeyondTheRangeOfNanosecondsDoesNotOverflow() {
        ExecutionContext never = new ExecutionContext(null, null, LOUNGE, clock, Instant.MAX);
        ExecutionContext longAgo = new ExecutionContext(null, null, LOUNGE, clock, Instant.MIN);

        assertThat(never.remaining()).isGreaterThan(Duration.ofDays(365L * 100));
        assertThat(longAgo.remaining()).isLessThan(Duration.ofDays(-365L * 100));
    }

    @Test
    void everyRequiredPartIsNamedWhenMissing() {
        Instant deadline = clock.instant();

        assertThatNullPointerException().isThrownBy(() -> new ExecutionContext(null, null, null, clock, deadline))
            .withMessage("resource");
        assertThatNullPointerException().isThrownBy(() -> new ExecutionContext(null, null, LOUNGE, null, deadline))
            .withMessage("clock");
        assertThatNullPointerException().isThrownBy(() -> new ExecutionContext(null, null, LOUNGE, clock, null))
            .withMessage("deadline");
        assertThatNullPointerException().isThrownBy(() ->
            new ExecutionContext(null, null, LOUNGE, clock, deadline, null, 0L)).withMessage("ticker");
    }

    @Test
    void theFactoryDerivesTheTickDeadlineFromTheWallDeadlineOnTheTickerGiven() {
        ManualTicker ticker = new ManualTicker(1_000L);

        ExecutionContext context = ExecutionContext.of(null, null, LOUNGE, clock,
            clock.instant().plusSeconds(30), ticker);

        assertThat(context.deadlineTick()).isEqualTo(1_000L + Duration.ofSeconds(30).toNanos());
        assertThat(context.remaining()).isEqualTo(Duration.ofSeconds(30));
        ticker.advance(Duration.ofSeconds(31));
        assertThat(context.remaining()).isEqualTo(Duration.ofSeconds(-1));
    }

    @Test
    void theFactoryRejectsANullTicker() {
        assertThatNullPointerException().isThrownBy(() -> ExecutionContext.of(null, null, LOUNGE, clock,
            clock.instant(), null)).withMessage("ticker");
    }

    @Test
    void equalityIgnoresWhichTickerReadsTheDeadlineButNotTheDeadlines() {
        Instant deadline = clock.instant().plusSeconds(30);
        ExecutionContext a = ExecutionContext.of("b", "t", LOUNGE, clock, deadline, new ManualTicker(5L));
        ExecutionContext sameOnAnotherTicker = ExecutionContext.of("b", "t", LOUNGE, clock, deadline,
            new ManualTicker(5L));
        ExecutionContext laterTick = ExecutionContext.of("b", "t", LOUNGE, clock, deadline, new ManualTicker(6L));
        ExecutionContext laterWall = ExecutionContext.of("b", "t", LOUNGE, clock, deadline.plusSeconds(1),
            new ManualTicker(5L));

        assertThat(a).isEqualTo(sameOnAnotherTicker).hasSameHashCodeAs(sameOnAnotherTicker);
        assertThat(a).isNotEqualTo(laterTick).isNotEqualTo(laterWall).isNotEqualTo("not a context");
    }

    @Test
    void anyOneComponentThatDiffersMakesTwoContextsUnequal() {
        Instant deadline = clock.instant().plusSeconds(30);
        ManualTicker ticker = new ManualTicker(5L);
        ExecutionContext base = ExecutionContext.of("b", "t", LOUNGE, clock, deadline, ticker);

        assertThat(base).isEqualTo(base).isEqualTo(ExecutionContext.of("b", "t", LOUNGE, clock, deadline, ticker));
        assertThat(base).isNotEqualTo(ExecutionContext.of("other", "t", LOUNGE, clock, deadline, ticker));
        assertThat(base).isNotEqualTo(ExecutionContext.of("b", "other", LOUNGE, clock, deadline, ticker));
        assertThat(base).isNotEqualTo(ExecutionContext.of("b", "t", QueueHarness.room("kitchen"), clock, deadline,
            ticker));
        assertThat(base).isNotEqualTo(ExecutionContext.of("b", "t", LOUNGE, new ManualClock(), deadline, ticker));
        assertThat(base).isNotEqualTo(null);
        assertThat(ExecutionContext.of(null, null, LOUNGE, clock, deadline, ticker))
            .isEqualTo(ExecutionContext.of(null, null, LOUNGE, clock, deadline, ticker))
            .isNotEqualTo(base);
    }
}
