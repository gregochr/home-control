package org.gregochr.home.platform.core.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.junit.jupiter.api.Test;

class TickerTest {

    private static final long FIVE_SECONDS = Duration.ofSeconds(5).toNanos();

    @Test
    void theSystemTickerNeverRunsBackwardsAndReadsBetweenTwoNanoTimeReadings() {
        LongSupplier system = Ticker.system();

        long before = System.nanoTime();
        long first = system.getAsLong();
        long second = system.getAsLong();
        long after = System.nanoTime();

        assertThat(first - before).isGreaterThanOrEqualTo(0);
        assertThat(second - first).isGreaterThanOrEqualTo(0);
        assertThat(after - second).isGreaterThanOrEqualTo(0);
    }

    @Test
    void theSystemTickerIsOneInstanceWhoeverAsks() {
        assertThat(Ticker.system()).isSameAs(Ticker.system());
        assertThat(Ticker.forClock(Clock.systemUTC())).isSameAs(Ticker.system());
        assertThat(Ticker.forClock(Clock.systemDefaultZone())).isSameAs(Ticker.system());
    }

    @Test
    void aPlainClockGetsAFreshFollowerEachTimeAndAFollowedClockItsOne() {
        Clock fixed = Clock.fixed(Instant.parse("2026-12-05T10:00:00Z"), ZoneId.of("UTC"));
        ManualClock manual = new ManualClock();

        assertThat(Ticker.forClock(fixed)).isNotSameAs(Ticker.forClock(fixed));
        assertThat(Ticker.forClock(manual)).isSameAs(Ticker.forClock(manual)).isSameAs(manual.followingTicker());
        assertThat(Ticker.following(fixed).getAsLong()).isEqualTo(Ticker.forClock(fixed).getAsLong());
    }

    @Test
    void theSystemClockInAnyZoneGetsTheSystemTicker() {
        for (Clock clock : new Clock[] {Clock.systemUTC(), Clock.systemDefaultZone(),
            Clock.system(ZoneId.of("Asia/Tokyo"))}) {
            long before = System.nanoTime();
            long reading = Ticker.forClock(clock).getAsLong();
            long after = System.nanoTime();

            assertThat(reading - before).as("%s", clock).isGreaterThanOrEqualTo(0);
            assertThat(after - reading).as("%s", clock).isGreaterThanOrEqualTo(0);
        }
    }

    @Test
    void aManualClockGetsATickerThatFollowsIt() {
        ManualClock clock = new ManualClock();
        LongSupplier ticker = Ticker.forClock(clock);
        long start = ticker.getAsLong();

        clock.advance(Duration.ofSeconds(5));
        assertThat(ticker.getAsLong() - start).isEqualTo(FIVE_SECONDS);

        clock.jumpTo(clock.instant().minusSeconds(1));
        assertThat(ticker.getAsLong() - start).isEqualTo(FIVE_SECONDS - Duration.ofSeconds(1).toNanos());
    }

    @Test
    void aFixedClockGetsAConstantTickerWithNanosecondResolution() {
        Clock fixed = Clock.fixed(Instant.parse("2026-12-05T10:00:00.000000007Z"), ZoneId.of("UTC"));
        LongSupplier ticker = Ticker.forClock(fixed);

        assertThat(ticker.getAsLong()).isEqualTo(ticker.getAsLong());
        assertThat(ticker.getAsLong() % 1_000_000_000L).isEqualTo(7);
    }

    @Test
    void aClockIsRequired() {
        assertThatNullPointerException().isThrownBy(() -> Ticker.forClock(null)).withMessage("clock");
    }

    @Test
    void durationsConvertToNanosecondsAndSaturateAtHalfTheRange() {
        long half = Long.MAX_VALUE / 2;

        assertThat(Ticker.nanos(Duration.ofSeconds(5))).isEqualTo(FIVE_SECONDS);
        assertThat(Ticker.nanos(Duration.ofSeconds(-5))).isEqualTo(-FIVE_SECONDS);
        assertThat(Ticker.nanos(Duration.ZERO)).isZero();
        assertThat(Ticker.nanos(Duration.ofSeconds(4_000_000_000L))).isEqualTo(4_000_000_000_000_000_000L);
        assertThat(Ticker.nanos(Duration.ofSeconds(5_000_000_000L))).isEqualTo(half);
        assertThat(Ticker.nanos(Duration.ofSeconds(-5_000_000_000L))).isEqualTo(-half);
        assertThat(Ticker.nanos(Duration.ofSeconds(Long.MAX_VALUE))).isEqualTo(half);
        assertThat(Ticker.nanos(Duration.ofSeconds(Long.MIN_VALUE))).isEqualTo(-half);
    }

    @Test
    void aTickerFollowingAClockSaturatesInsteadOfThrowingAtTheEndsOfTime() {
        long half = Long.MAX_VALUE / 2;

        assertThat(Ticker.forClock(Clock.fixed(Instant.MAX, ZoneId.of("UTC"))).getAsLong()).isEqualTo(half);
        assertThat(Ticker.forClock(Clock.fixed(Instant.MIN, ZoneId.of("UTC"))).getAsLong()).isEqualTo(-half);
        assertThat(Ticker.forClock(Clock.fixed(Instant.parse("2300-01-01T00:00:00Z"), ZoneId.of("UTC")))
            .getAsLong()).isEqualTo(half);
    }
}
