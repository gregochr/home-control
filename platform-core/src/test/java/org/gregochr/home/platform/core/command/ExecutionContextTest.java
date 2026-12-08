package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Duration;
import java.time.Instant;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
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
}
