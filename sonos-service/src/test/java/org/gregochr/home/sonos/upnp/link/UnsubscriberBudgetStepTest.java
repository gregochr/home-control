package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.EventService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What is left of the shutdown budget, on the monotonic ticker. Once the book is closed an UNSUBSCRIBE gets only the
 * rest of the budget and none when it is gone, so a late result never holds shutdown up. A step of the wall clock must
 * neither use up the budget (no UNSUBSCRIBE is sent, and the speaker's lease is left to run out) nor stretch it. The
 * wall clock is stepped by an hour while the ticker, coupled to it, only moves with {@code advance}.
 *
 * <p>Regression pins, which also pass on the wall-clock code: the budget counted down on the ticker, and the
 * ordinary call time before the book is closed.
 */
class UnsubscriberBudgetStepTest {

    private static final Duration BUDGET = Duration.ofSeconds(2);
    private static final Duration HOUR = Duration.ofHours(1);

    private final ManualClock clock = new ManualClock();
    private final LinkClocks clocks = new LinkClocks(clock, clock.ticker());
    private final SubscriptionBook book = new SubscriptionBook();
    private SubHarness h;
    private Unsubscriber unsubscriber;

    @BeforeEach
    void closeTheBook() {
        clock.coupleTicker(new ManualTicker());
        LinkTimings timings = TestTimings.of(Duration.ofSeconds(20), BUDGET, Duration.ofSeconds(1),
            Duration.ofSeconds(4));
        h = new SubHarness(timings, Runnable::run, clock);
        h.acceptUnsubscribe();
        unsubscriber = new Unsubscriber(h.gena, book, timings, Runnable::run);
        book.close(clocks, Deadline.after(clock.ticker(), BUDGET));
    }

    @AfterEach
    void stop() {
        h.close();
    }

    private int unsubscribes() {
        return h.seen("UNSUBSCRIBE").size();
    }

    private void unsubscribe() {
        unsubscriber.unsubscribe(h.address(), EventService.AV_TRANSPORT, "uuid:FAKE-SID-1");
    }

    @Test
    void aStepForwardsDoesNotUseUpTheBudget() {
        clock.jumpTo(clock.instant().plus(HOUR));
        unsubscribe();
        assertThat(unsubscribes()).isEqualTo(1);
    }

    @Test
    void whatIsLeftIsCountedOnTheTickerAndNothingIsSentOnceItIsGone() {
        clock.advance(BUDGET.minusSeconds(1));
        unsubscribe();
        assertThat(unsubscribes()).as("1 s of the budget left").isEqualTo(1);
        clock.advance(Duration.ofSeconds(1));
        unsubscribe();
        assertThat(unsubscribes()).as("exactly at the end of the budget").isEqualTo(1);
    }

    @Test
    void aStepBackwardsDoesNotStretchTheBudget() {
        clock.jumpTo(clock.instant().minus(HOUR));
        clock.advance(BUDGET);
        unsubscribe();
        assertThat(unsubscribes()).isZero();
    }

    @Test
    void beforeTheBookIsClosedACallHasTheOrdinaryCallTimeWhateverTheClocksDo() {
        SubscriptionBook open = new SubscriptionBook();
        Unsubscriber ordinary = new Unsubscriber(h.gena, open, TestTimings.normal(), Runnable::run);
        clock.jumpTo(clock.instant().minus(HOUR));
        clock.advance(BUDGET.multipliedBy(10));
        ordinary.unsubscribe(h.address(), EventService.AV_TRANSPORT, "uuid:FAKE-SID-1");
        assertThat(unsubscribes()).isEqualTo(1);
    }
}
