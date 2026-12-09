package org.gregochr.home.platform.core.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.junit.jupiter.api.Test;

class DeadlineTest {

    private static final long HALF = Long.MAX_VALUE / 2;
    private static final Duration FIVE = Duration.ofSeconds(5);
    /** The longest duration there is. */
    private static final Duration FOREVER = Duration.ofSeconds(Long.MAX_VALUE, 999_999_999);

    private final ManualTicker ticker = new ManualTicker();

    @Test
    void aDeadlineAfterALengthFallsThatFarFromNow() {
        Deadline deadline = Deadline.after(ticker, FIVE);

        assertThat(deadline.tick()).isEqualTo(7_000_000_000L + FIVE.toNanos());
        assertThat(deadline.remaining()).isEqualTo(FIVE);
        assertThat(deadline.remainingNanos()).isEqualTo(FIVE.toNanos());
    }

    @Test
    void aDeadlineAtATickFallsThere() {
        Deadline deadline = Deadline.at(ticker, 9_000_000_000L);

        assertThat(deadline.tick()).isEqualTo(9_000_000_000L);
        assertThat(deadline.remaining()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void theRootsRefuseNulls() {
        assertThatNullPointerException().isThrownBy(() -> Deadline.after(null, FIVE)).withMessage("ticker");
        assertThatNullPointerException().isThrownBy(() -> Deadline.after(ticker, null)).withMessage("length");
        assertThatNullPointerException().isThrownBy(() -> Deadline.at(null, 1)).withMessage("ticker");
    }

    @Test
    void theTimeLeftShrinksAsTheTickerAdvancesAndGoesNegativeAfterwards() {
        Deadline deadline = Deadline.after(ticker, FIVE);

        ticker.advance(Duration.ofSeconds(2));
        assertThat(deadline.remaining()).isEqualTo(Duration.ofSeconds(3));
        ticker.advance(Duration.ofSeconds(4));
        assertThat(deadline.remaining()).isEqualTo(Duration.ofSeconds(-1));
    }

    @Test
    void aDeadlineHasPassedFromTheMomentNoTimeIsLeft() {
        Deadline deadline = Deadline.after(ticker, FIVE);

        ticker.advance(FIVE.minusNanos(1));
        assertThat(deadline.hasPassed()).isFalse();
        assertThat(deadline.remainingNanos()).isEqualTo(1);

        ticker.advance(Duration.ofNanos(1));
        assertThat(deadline.hasPassed()).isTrue();
        assertThat(deadline.remainingNanos()).isZero();

        ticker.advance(Duration.ofNanos(1));
        assertThat(deadline.hasPassed()).isTrue();
        assertThat(deadline.remainingNanos()).isEqualTo(-1);
    }

    @Test
    void aDeadlineOfZeroLengthHasPassedAtOnce() {
        assertThat(Deadline.after(ticker, Duration.ZERO).hasPassed()).isTrue();
        assertThat(Deadline.after(ticker, Duration.ofNanos(1)).hasPassed()).isFalse();
    }

    @Test
    void theEarlierOfTwoDeadlinesIsReturnedWhicheverWayRound() {
        Deadline soon = Deadline.after(ticker, Duration.ofSeconds(1));
        Deadline later = Deadline.after(ticker, Duration.ofSeconds(2));

        assertThat(soon.earlier(later)).isSameAs(soon);
        assertThat(later.earlier(soon)).isSameAs(soon);
    }

    @Test
    void onATieTheEarlierIsThisDeadline() {
        Deadline first = Deadline.after(ticker, FIVE);
        Deadline second = Deadline.at(ticker, first.tick());

        assertThat(first.earlier(second)).isSameAs(first);
        assertThat(second.earlier(first)).isSameAs(second);
    }

    @Test
    void theEarlierOfTwoDeadlinesOneNanosecondApartIsTheOneBefore() {
        Deadline before = Deadline.at(ticker, 100);
        Deadline after = Deadline.at(ticker, 101);

        assertThat(after.earlier(before)).isSameAs(before);
        assertThat(before.earlier(after)).isSameAs(before);
    }

    @Test
    void deadlinesOnDifferentTickersCannotBeCompared() {
        Deadline mine = Deadline.after(ticker, FIVE);
        Deadline theirs = Deadline.after(new ManualTicker(), FIVE);

        assertThatIllegalArgumentException().isThrownBy(() -> mine.earlier(theirs))
            .withMessageContaining("different tickers");
        assertThatNullPointerException().isThrownBy(() -> mine.earlier(null)).withMessage("other");
    }

    @Test
    void atMostKeepsThisDeadlineWhenItIsEarlierOrTheSameAndOtherwiseShortensIt() {
        Deadline deadline = Deadline.after(ticker, FIVE);

        assertThat(deadline.atMost(Duration.ofSeconds(6))).isSameAs(deadline);
        assertThat(deadline.atMost(FIVE)).isSameAs(deadline);
        Deadline shorter = deadline.atMost(FIVE.minusNanos(1));
        assertThat(shorter).isNotSameAs(deadline);
        assertThat(shorter.remainingNanos()).isEqualTo(FIVE.toNanos() - 1);
        assertThat(deadline.remaining()).isEqualTo(FIVE);
    }

    @Test
    void atMostCountsTheLimitFromNowNotFromWhenTheDeadlineWasMade() {
        Deadline deadline = Deadline.after(ticker, FIVE);
        ticker.advance(Duration.ofSeconds(3));

        assertThat(deadline.atMost(Duration.ofSeconds(1)).remaining()).isEqualTo(Duration.ofSeconds(1));
        assertThat(deadline.atMost(Duration.ofSeconds(4))).isSameAs(deadline);
    }

    @Test
    void atMostOfANegativeLimitIsAlreadyPassed() {
        Deadline deadline = Deadline.after(ticker, FIVE).atMost(Duration.ofSeconds(-1));

        assertThat(deadline.hasPassed()).isTrue();
        assertThat(deadline.remaining()).isEqualTo(Duration.ofSeconds(-1));
    }

    @Test
    void atMostRefusesANullLimit() {
        Deadline deadline = Deadline.after(ticker, FIVE);

        assertThatNullPointerException().isThrownBy(() -> deadline.atMost(null)).withMessage("limit");
    }

    @Test
    void plusNanosMovesTheDeadlineEitherWay() {
        Deadline deadline = Deadline.after(ticker, FIVE);

        assertThat(deadline.plusNanos(10).remainingNanos()).isEqualTo(FIVE.toNanos() + 10);
        assertThat(deadline.plusNanos(-10).remainingNanos()).isEqualTo(FIVE.toNanos() - 10);
        assertThat(deadline.plusNanos(0).remainingNanos()).isEqualTo(FIVE.toNanos());
        assertThat(deadline.remainingNanos()).isEqualTo(FIVE.toNanos());
    }

    @Test
    void plusNanosCanMoveADeadlineIntoThePast() {
        Deadline deadline = Deadline.after(ticker, FIVE).plusNanos(-FIVE.toNanos());

        assertThat(deadline.hasPassed()).isTrue();
        assertThat(deadline.plusNanos(1).hasPassed()).isFalse();
    }

    @Test
    void aLengthTooLongToAddSaturatesAtAboutOneHundredAndFortySixYears() {
        assertThat(Deadline.after(ticker, FOREVER).remainingNanos()).isEqualTo(HALF);
        assertThat(Deadline.after(ticker, FOREVER.negated()).remainingNanos()).isEqualTo(-HALF);
        assertThat(Deadline.after(ticker, Duration.ofNanos(Long.MAX_VALUE)).remainingNanos()).isEqualTo(HALF);
        assertThat(Deadline.after(ticker, Duration.ofNanos(Long.MIN_VALUE)).remainingNanos()).isEqualTo(-HALF);
    }

    @Test
    void movingAnAlreadySaturatedDeadlineStaysWithinHalfTheRange() {
        Deadline never = Deadline.after(ticker, FOREVER);

        assertThat(never.plusNanos(1).remainingNanos()).isEqualTo(HALF);
        assertThat(never.plusNanos(Long.MAX_VALUE).remainingNanos()).isEqualTo(HALF);
        assertThat(never.plusNanos(-1).remainingNanos()).isEqualTo(HALF - 1);
        assertThat(never.plusNanos(Long.MIN_VALUE).remainingNanos()).isZero();
    }

    @Test
    void movingAnAlreadySaturatedPastDeadlineStaysWithinHalfTheRange() {
        Deadline longAgo = Deadline.after(ticker, FOREVER.negated());

        assertThat(longAgo.plusNanos(-1).remainingNanos()).isEqualTo(-HALF);
        assertThat(longAgo.plusNanos(Long.MIN_VALUE).remainingNanos()).isEqualTo(-HALF);
        assertThat(longAgo.plusNanos(Long.MAX_VALUE).remainingNanos()).isZero();
        assertThat(longAgo.plusNanos(1).remainingNanos()).isEqualTo(-HALF + 1);
    }

    @Test
    void atMostOfAHugeLimitKeepsTheNearerDeadlineAndOfAHugeNegativeOneSaturates() {
        Deadline deadline = Deadline.after(ticker, FIVE);

        assertThat(deadline.atMost(FOREVER)).isSameAs(deadline);
        assertThat(deadline.atMost(Duration.ofNanos(Long.MAX_VALUE))).isSameAs(deadline);
        assertThat(deadline.atMost(FOREVER.negated()).remainingNanos()).isEqualTo(-HALF);
        assertThat(Deadline.after(ticker, FOREVER).atMost(FOREVER).remainingNanos())
            .isEqualTo(HALF);
    }

    @Test
    void aTickerThatStartsJustBelowTheTopOfTheRangeAndWrapsStillOrdersDeadlines() {
        ManualTicker nearTheTop = new ManualTicker(Long.MAX_VALUE - 10);
        Deadline soon = Deadline.after(nearTheTop, Duration.ofNanos(5));
        Deadline later = Deadline.after(nearTheTop, Duration.ofNanos(50));

        assertThat(later.tick()).isNegative();
        assertThat(soon.remainingNanos()).isEqualTo(5);
        assertThat(later.remainingNanos()).isEqualTo(50);
        assertThat(later.earlier(soon)).isSameAs(soon);
        assertThat(soon.earlier(later)).isSameAs(soon);
        assertThat(soon.hasPassed()).isFalse();

        nearTheTop.advance(Duration.ofNanos(5));
        assertThat(soon.hasPassed()).isTrue();
        assertThat(later.hasPassed()).isFalse();
        nearTheTop.advance(Duration.ofNanos(1));
        assertThat(soon.remainingNanos()).isEqualTo(-1);
        assertThat(later.remainingNanos()).isEqualTo(44);
    }

    @Test
    void movingAndShorteningADeadlineAcrossTheWrapStillWorks() {
        ManualTicker nearTheTop = new ManualTicker(Long.MAX_VALUE - 10);
        Deadline deadline = Deadline.after(nearTheTop, Duration.ofNanos(5));

        assertThat(deadline.plusNanos(100).remainingNanos()).isEqualTo(105);
        assertThat(deadline.plusNanos(-100).remainingNanos()).isEqualTo(-95);
        assertThat(deadline.atMost(Duration.ofNanos(2)).remainingNanos()).isEqualTo(2);
        assertThat(deadline.atMost(Duration.ofNanos(20))).isSameAs(deadline);
    }

    @Test
    void aTickerThatStartsAtTheBottomOfTheRangeWorksToo() {
        ManualTicker nearTheBottom = new ManualTicker(Long.MIN_VALUE + 3);
        Deadline deadline = Deadline.after(nearTheBottom, Duration.ofNanos(-10));

        assertThat(deadline.tick()).isGreaterThan(0);
        assertThat(deadline.remainingNanos()).isEqualTo(-10);
        assertThat(deadline.hasPassed()).isTrue();
    }

    @Test
    void theTimeLeftIsOneReadOfTheTickerAndNoMore() {
        AtomicLong reads = new AtomicLong();
        LongSupplier counting = reads::incrementAndGet;
        Deadline deadline = Deadline.at(counting, 100);

        assertThat(reads).hasValue(0);
        deadline.remaining();
        assertThat(reads).hasValue(1);
        deadline.remainingNanos();
        assertThat(reads).hasValue(2);
        deadline.hasPassed();
        assertThat(reads).hasValue(3);
        deadline.plusNanos(1);
        assertThat(reads).hasValue(4);
        deadline.atMost(Duration.ofSeconds(1));
        assertThat(reads).hasValue(5);
    }

    @Test
    void makingADeadlineReadsTheTickerOnceAndMakingOneAtATickNotAtAll() {
        AtomicLong reads = new AtomicLong();
        LongSupplier counting = reads::incrementAndGet;

        Deadline.at(counting, 5);
        assertThat(reads).hasValue(0);
        Deadline.after(counting, FIVE);
        assertThat(reads).hasValue(1);
    }

    @Test
    void earlierDoesNotReadTheTicker() {
        AtomicLong reads = new AtomicLong();
        LongSupplier counting = reads::incrementAndGet;
        Deadline first = Deadline.at(counting, 5);
        Deadline second = Deadline.at(counting, 6);

        first.earlier(second);

        assertThat(reads).hasValue(0);
    }

    @Test
    void toStringShowsTheTickAndDoesNotReadTheTicker() {
        AtomicLong reads = new AtomicLong();
        Deadline deadline = Deadline.at(reads::incrementAndGet, 42);

        assertThat(deadline).hasToString("Deadline[tick=42]");
        assertThat(reads).hasValue(0);
    }

    @Test
    void aDeadlineIsKnownOnlyByIdentity() {
        Deadline one = Deadline.at(ticker, 42);
        Deadline two = Deadline.at(ticker, 42);

        assertThat(one).isNotEqualTo(two).isEqualTo(one);
    }

    @Test
    void aWallClockMomentIsMeasuredFromNowOnTheTickerThatGoesWithTheClock() {
        ManualClock clock = new ManualClock();
        Instant until = clock.instant().plusSeconds(5);

        Deadline deadline = Deadline.untilWallClock(clock, until);

        assertThat(deadline.remaining()).isEqualTo(FIVE);
        clock.advance(Duration.ofSeconds(2));
        assertThat(deadline.remaining()).isEqualTo(Duration.ofSeconds(3));
        assertThat(Instant.EPOCH.plusNanos(deadline.tick())).isEqualTo(until);
    }

    @Test
    void aDeadlineMadeWithAtFarOutsideTheRangeIsSaturatedWhenMoved() {
        long now = ticker.getAsLong();

        assertThat(Deadline.at(ticker, now + HALF + 100).plusNanos(HALF).remainingNanos()).isEqualTo(HALF);
        assertThat(Deadline.at(ticker, now + HALF + 100).plusNanos(-HALF).remainingNanos()).isZero();
        assertThat(Deadline.at(ticker, now + Long.MAX_VALUE).plusNanos(1).remainingNanos()).isEqualTo(HALF);
        assertThat(Deadline.at(ticker, now + Long.MIN_VALUE).plusNanos(-1).remainingNanos()).isEqualTo(-HALF);
        assertThat(Deadline.at(ticker, now - HALF - 100).plusNanos(-HALF).remainingNanos()).isEqualTo(-HALF);
        assertThat(Deadline.at(ticker, now - HALF - 100).plusNanos(HALF).remainingNanos()).isZero();
    }

    @Test
    void atMostOfADeadlineFarOutsideTheRangeStillPicksTheNearerOne() {
        long now = ticker.getAsLong();

        assertThat(Deadline.at(ticker, now + Long.MAX_VALUE).atMost(FIVE).remainingNanos()).isEqualTo(FIVE.toNanos());
        assertThat(Deadline.at(ticker, now + Long.MIN_VALUE).atMost(FIVE).remainingNanos())
            .isEqualTo(Long.MIN_VALUE);
    }

    @Test
    void aWallClockMomentOnAClockThatIsNotTheSystemClockNeverReadsTheClock() {
        AtomicLong reads = new AtomicLong();
        Instant until = Instant.parse("2026-12-05T10:00:05Z");
        Clock stepping = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return until.minusSeconds(100).plusNanos(reads.incrementAndGet());
            }
        };

        Deadline deadline = Deadline.untilWallClock(stepping, until);

        assertThat(reads).hasValue(0);
        assertThat(Instant.EPOCH.plusNanos(deadline.tick())).isEqualTo(until);
    }

    @Test
    void wallClockDeadlinesOnAManualClockCanBeComparedBecauseTheyShareItsFollowingTicker() {
        ManualClock clock = new ManualClock();
        Deadline soon = Deadline.untilWallClock(clock, clock.instant().plusSeconds(1));
        Deadline later = Deadline.untilWallClock(clock, clock.instant().plusSeconds(2));

        assertThat(later.earlier(soon)).isSameAs(soon);
        assertThat(soon.earlier(later)).isSameAs(soon);
        assertThat(soon.isOn(clock.followingTicker())).isTrue();
        assertThat(soon.isOn(ticker)).isFalse();
    }

    @Test
    void aWallClockMomentInThePastIsAlreadyPassed() {
        ManualClock clock = new ManualClock();

        Deadline deadline = Deadline.untilWallClock(clock, clock.instant().minusSeconds(1));

        assertThat(deadline.hasPassed()).isTrue();
        assertThat(deadline.remaining()).isEqualTo(Duration.ofSeconds(-1));
    }

    @Test
    void aWallClockMomentOnTheSystemClockIsMeasuredOnTheSystemTicker() {
        Clock system = Clock.systemUTC();
        long before = System.nanoTime();

        Deadline deadline = Deadline.untilWallClock(system, system.instant().plusSeconds(60));

        long after = System.nanoTime();
        assertThat(deadline.tick() - before).isBetween(Duration.ofSeconds(59).toNanos(),
            Duration.ofSeconds(61).toNanos() + (after - before));
    }
}
