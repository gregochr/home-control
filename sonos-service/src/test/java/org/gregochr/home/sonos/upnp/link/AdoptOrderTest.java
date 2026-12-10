package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;

/**
 * The first event of a SID a renewal moves to reaches the lane before the events that follow it, whichever thread
 * gets to the lane first. Each test fixes the interleaving by hand: {@link SubscriptionBook#deliveryOf} decides
 * under the book's lock, and the test runs what it returns when it chooses.
 */
class AdoptOrderTest {

    private static final InetSocketAddress ADDRESS = new InetSocketAddress(Ip.doc(1), 1400);
    private static final String OLD = "uuid:OLD";
    private static final String NEW = "uuid:NEW";
    private static final String TOKEN = "token";

    private final ManualClock clock = new ManualClock();
    private final SubscriptionBook book = new SubscriptionBook();
    private final List<Long> applied = new CopyOnWriteArrayList<>();
    private final AtomicInteger gaps = new AtomicInteger();
    private final AtomicInteger silenceChanges = new AtomicInteger();
    private final Lane lane = new Lane(16, Runnable::run, new Lane.Sink() {
        @Override
        public void apply(Lane.Event event) {
            applied.add(event.seq());
        }

        @Override
        public void gap() {
            gaps.incrementAndGet();
        }
    }, true);
    private SubscriptionBook.Entry entry;

    private Lease lease() {
        return new Lease(Deadline.after(clock.ticker(), Duration.ofMinutes(30)), clock.instant().plusSeconds(1800));
    }

    private void renewing() {
        entry = book.begin(new LinkKey(FakeIds.player(1), EventService.AV_TRANSPORT), ADDRESS, 1, TOKEN, lane,
            Duration.ofSeconds(1));
        lane.resolve(OLD);
        entry.state = new SubState.Renewing(OLD, TOKEN, lease(), false);
    }

    /** What the renewal's answer does under the lock: the new SID becomes the active one and the lane adopts it. */
    private boolean adoptNewSid() {
        entry.state = new SubState.Active(NEW, TOKEN, lease());
        return lane.adopt(NEW);
    }

    private void deliver(Lane.Event event) {
        book.deliveryOf(TOKEN, event, silenceChanges::incrementAndGet).ifPresent(Runnable::run);
    }

    @Test
    void aHeldFirstEventStillOnItsWayToTheLaneIsAheadOfTheEventThatFollowsItsAdoption() {
        renewing();
        Runnable first = book.deliveryOf(TOKEN, SubHarness.event(NEW, 0), silenceChanges::incrementAndGet)
            .orElseThrow();
        // The renewal answers before the first event's thread has reached the lane.
        adoptNewSid();
        lane.resume();
        deliver(SubHarness.event(NEW, 1));
        first.run();

        assertThat(applied).containsExactly(0L, 1L);
        assertThat(gaps).hasValue(0);
    }

    @Test
    void aFirstEventHeldBeforeTheRenewalIsAdoptedIsQueuedByTheAdoptionAndCountsAsHeard() {
        renewing();
        deliver(SubHarness.event(NEW, 0));
        assertThat(applied).isEmpty();

        assertThat(adoptNewSid()).as("a held event carried the new SID").isTrue();
        lane.resume();

        assertThat(applied).containsExactly(0L);
        assertThat(gaps).hasValue(0);
    }

    @Test
    void anOverflowOfTheHeldEventsIsAGapSignalledWhenTheDeliveryRuns() {
        renewing();
        for (long seq = 0; seq < 16; seq++) {
            deliver(SubHarness.event(NEW, seq));
        }
        assertThat(gaps).hasValue(0);

        Runnable overflowing = book.deliveryOf(TOKEN, SubHarness.event(NEW, 16), silenceChanges::incrementAndGet)
            .orElseThrow();
        assertThat(gaps).as("the gap is signalled outside the lock, by the returned delivery").hasValue(0);
        overflowing.run();

        assertThat(gaps).hasValue(1);
    }

    @Test
    void anEventHeldForARenewalThatKeptItsSidIsDiscardedAndClearsNoSilence() {
        renewing();
        deliver(SubHarness.event(NEW, 0));
        lane.releaseHeld();
        adoptNewSid();
        lane.resume();

        assertThat(applied).isEmpty();
        assertThat(silenceChanges).hasValue(0);
    }
}
