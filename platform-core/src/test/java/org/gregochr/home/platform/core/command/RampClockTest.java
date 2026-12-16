package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Ticker;
import org.junit.jupiter.api.Test;

/** A ramp's wall-clock start is turned into a ticker reading once, as the command starts. */
class RampClockTest {

    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");
    private static final long TICK = 5_000_000_000L;

    private final ManualClock clock = new ManualClock(NOW);
    private final ExecutionContext context = new ExecutionContext(null, null,
        QueueHarness.room("lounge"), clock, () -> TICK, 0L, CommandLedger.unavailable());

    @Test
    void withNoStartAtTheRampStartsNowOnBothClocks() {
        RampClock.Start start = RampClock.start(context, null);

        assertThat(start.startAt()).isEqualTo(NOW);
        assertThat(start.startTick()).isEqualTo(TICK);
    }

    @Test
    void aStartAtInTheFutureIsThatFarAheadOnTheTicker() {
        RampClock.Start start = RampClock.start(context, NOW.plusSeconds(90));

        assertThat(start.startAt()).isEqualTo(NOW.plusSeconds(90));
        assertThat(start.startTick()).isEqualTo(TICK + Ticker.nanos(Duration.ofSeconds(90)));
    }

    @Test
    void aStartAtInThePastIsThatFarBehindOnTheTickerWithTheNanosKept() {
        Instant earlier = NOW.minusSeconds(1200).minusNanos(500);

        assertThat(RampClock.startTick(context, earlier))
            .isEqualTo(TICK - Ticker.nanos(Duration.ofSeconds(1200).plusNanos(500)));
    }
}
