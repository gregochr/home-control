package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;

/** The book's small behaviours: what a transition cancels, closes and forgets, and what its answers say. */
class SubscriptionBookKillTest {

    private static final InetSocketAddress ADDRESS = new InetSocketAddress(Ip.doc(1), 1400);
    private static final InetSocketAddress MOVED = new InetSocketAddress(Ip.doc(2), 1400);

    private final ManualClock clock = new ManualClock();
    private final LinkClocks clocks = new LinkClocks(clock, clock.ticker());
    private final SubscriptionBook book = new SubscriptionBook();
    private final List<Long> applied = new CopyOnWriteArrayList<>();
    private final AtomicInteger cancelled = new AtomicInteger();

    private static LinkKey key(int player) {
        return new LinkKey(FakeIds.player(player), EventService.AV_TRANSPORT);
    }

    private Lease lease(Duration from) {
        return new Lease(Deadline.after(clock.ticker(), from), clock.instant().plus(from));
    }

    private Lane lane() {
        return new Lane(8, Runnable::run, new Lane.Sink() {
            @Override
            public void apply(Lane.Event event) {
                applied.add(event.seq());
            }

            @Override
            public void gap() {
                applied.add(-1L);
            }
        }, false);
    }

    private SubscriptionBook.Entry begin(int player, String token, InetSocketAddress address, Lane lane) {
        return book.begin(key(player), address, 1, token, lane, Duration.ofSeconds(1));
    }

    private int countCancelsOf(SubscriptionBook.Entry entry) {
        ScheduledHandle counting = cancelled::incrementAndGet;
        entry.renewTimer = counting;
        entry.initialTimer = counting;
        entry.retryTimer = counting;
        return 3;
    }

    @Test
    void makingAnEntryAbsentCancelsAllThreeOfItsTimers() {
        SubscriptionBook.Entry entry = begin(1, "t", ADDRESS, lane());
        int timers = countCancelsOf(entry);
        book.absent(entry);
        assertThat(cancelled).hasValue(timers);
    }

    @Test
    void beginningAnEntryAgainCancelsAllThreeOfItsTimers() {
        SubscriptionBook.Entry entry = begin(1, "t", ADDRESS, lane());
        int timers = countCancelsOf(entry);
        begin(1, "t2", ADDRESS, lane());
        assertThat(cancelled).hasValue(timers);
    }

    @Test
    void droppingAnEntryCancelsAllThreeOfItsTimersAndClosesItsLane() {
        Lane lane = lane();
        SubscriptionBook.Entry entry = begin(1, "t", ADDRESS, lane);
        entry.state = new SubState.Active("s", "t", lease(Duration.ofMinutes(1)));
        lane.resolve("s");
        int timers = countCancelsOf(entry);

        book.drop(entry);

        assertThat(cancelled).hasValue(timers);
        lane.offer(new Lane.Event("s", 0, ""));
        assertThat(applied).as("a closed lane ignores events").isEmpty();
        assertThat(book.get(key(1))).isNull();
        assertThat(book.lookup("t")).isEmpty();
    }

    @Test
    void droppingAnEntryWithNoLaneIsFine() {
        SubscriptionBook.Entry entry = begin(1, "t", ADDRESS, null);
        assertThat(book.drop(entry)).isFalse();
    }

    @Test
    void droppingASilentEntryTellsSoAndForgetsItsSilence() {
        SubscriptionBook.Entry entry = begin(1, "t", ADDRESS, lane());
        book.addSilent(entry.key);
        assertThat(book.drop(entry)).isTrue();
        assertThat(book.anySilent()).isFalse();
    }

    @Test
    void aKeyCanBeMarkedSilentOnlyOnceAndUnmarkedOnlyWhenItIs() {
        assertThat(book.removeSilent(key(1))).as("nothing to remove").isFalse();
        assertThat(book.addSilent(key(1))).isTrue();
        assertThat(book.addSilent(key(1))).as("already silent").isFalse();
        assertThat(book.removeSilent(key(1))).isTrue();
        assertThat(book.removeSilent(key(1))).isFalse();
    }

    @Test
    void movingAnEntryToAnotherAddressForgetsOnlyItsOwnLapsingSids() {
        SubscriptionBook.Entry moving = begin(1, "t1", ADDRESS, lane());
        book.addLapsing(new SubscriptionBook.Lapsing(key(1), ADDRESS, "mine", lease(Duration.ofMinutes(1))));
        book.addLapsing(new SubscriptionBook.Lapsing(key(2), ADDRESS, "other", lease(Duration.ofMinutes(1))));
        assertThat(moving.address).isEqualTo(ADDRESS);

        begin(1, "t1b", MOVED, lane());

        assertThat(book.lapsingCount()).isEqualTo(1);
        assertThat(book.takeLapsing(key(2), clocks)).extracting(SubscriptionBook.Lapsing::sid).containsExactly("other");
    }

    @Test
    void beginningAnEntryAtTheSameAddressKeepsItsLapsingSids() {
        begin(1, "t1", ADDRESS, lane());
        book.addLapsing(new SubscriptionBook.Lapsing(key(1), ADDRESS, "mine", lease(Duration.ofMinutes(1))));
        begin(1, "t1b", ADDRESS, lane());
        assertThat(book.lapsingCount()).isEqualTo(1);
    }

    @Test
    void aReleasedSidIsNotedOnlyWhenItIsTheRenewingEntrysLiveSidThatIsBeingUnsubscribed() {
        SubscriptionBook.Entry entry = begin(1, "t", ADDRESS, lane());
        entry.state = new SubState.Renewing("live", "t", lease(Duration.ofMinutes(1)), false);
        SubscriptionBook.Lapsing other = new SubscriptionBook.Lapsing(key(1), ADDRESS, "another",
            lease(Duration.ofMinutes(1)));
        SubscriptionBook.Lapsing live = new SubscriptionBook.Lapsing(key(1), ADDRESS, "live",
            lease(Duration.ofMinutes(1)));

        book.noteReleased(entry, List.of(other));
        assertThat(book.releasedCount()).as("only another SID was being unsubscribed").isZero();

        book.noteReleased(entry, List.of(other, live));
        assertThat(book.releasedCount()).isEqualTo(1);
        assertThat(book.settleReleased("live")).isTrue();
        assertThat(book.settleReleased("live")).isFalse();
    }

    @Test
    void aNotActiveEntryIsNotNotedAsReleased() {
        SubscriptionBook.Entry entry = begin(1, "t", ADDRESS, lane());
        entry.state = new SubState.Active("live", "t", lease(Duration.ofMinutes(1)));
        book.noteReleased(entry, List.of(new SubscriptionBook.Lapsing(key(1), ADDRESS, "live",
            lease(Duration.ofMinutes(1)))));
        assertThat(book.releasedCount()).isZero();
    }

    @Test
    void anEntryKnowsWhichStateItIsIn() {
        SubscriptionBook.Entry entry = begin(1, "t", ADDRESS, lane());
        assertThat(entry.subscribing()).isTrue();
        assertThat(entry.active()).isFalse();
        assertThat(entry.absent()).isFalse();
        entry.state = new SubState.Active("s", "t", lease(Duration.ofMinutes(1)));
        assertThat(entry.subscribing()).isFalse();
        assertThat(entry.active()).isTrue();
        entry.state = new SubState.Renewing("s", "t", lease(Duration.ofMinutes(1)), false);
        assertThat(entry.active()).isFalse();
        book.absent(entry);
        assertThat(entry.absent()).isTrue();
        assertThat(entry.active()).isFalse();
        assertThat(entry.subscribing()).isFalse();
    }

    @Test
    void anEventToASubscribingEntryOfAnySidCountsAsHeardAndClearsItsSilence() {
        SubscriptionBook.Entry entry = begin(1, "t", ADDRESS, lane());
        book.addSilent(entry.key);
        AtomicInteger told = new AtomicInteger();

        book.deliveryOf("t", new Lane.Event("any", 0, ""), told::incrementAndGet).orElseThrow().run();

        assertThat(entry.notified).isTrue();
        assertThat(book.anySilent()).isFalse();
        assertThat(told).hasValue(1);
    }
}
