package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;

class SubscriptionBookTest {

    private static final InetSocketAddress ADDRESS = new InetSocketAddress(Ip.doc(1), 1400);

    private final ManualClock clock = new ManualClock();
    private final LinkClocks clocks = new LinkClocks(clock, clock.ticker());
    private final SubscriptionBook book = new SubscriptionBook();

    /** A lease that ends {@code from} now on both clocks, which move together here. */
    private Lease lease(Duration from) {
        return new Lease(Deadline.after(clock.ticker(), from), clock.instant().plus(from));
    }

    private static LinkKey key(int player) {
        return new LinkKey(FakeIds.player(player), EventService.AV_TRANSPORT);
    }

    private SubscriptionBook.Entry begin(int player, String token) {
        return book.begin(key(player), ADDRESS, 1, token, null, Duration.ofSeconds(1));
    }

    @Test
    void aLapsingSidNeverPrintsItsSid() {
        assertThat(new SubscriptionBook.Lapsing(key(1), ADDRESS, "uuid:SECRET", lease(Duration.ZERO)).toString())
            .doesNotContain("SECRET").startsWith("Lapsing[");
    }

    @Test
    void everyStateKnowsItsTokenAndAbsentHasNone() {
        assertThat(SubscriptionBook.tokenOf(new SubState.Absent())).isNull();
        assertThat(SubscriptionBook.tokenOf(new SubState.Subscribing("a"))).isEqualTo("a");
        assertThat(SubscriptionBook.tokenOf(new SubState.Active("s", "b", lease(Duration.ZERO)))).isEqualTo("b");
        assertThat(SubscriptionBook.tokenOf(new SubState.Renewing("s", "c", lease(Duration.ZERO), false)))
            .isEqualTo("c");
    }

    @Test
    void anEntryThatIsAbsentCanBeDroppedAndMadeAbsentAgain() {
        SubscriptionBook.Entry entry = begin(1, "t1");
        book.absent(entry);
        assertThat(entry.absent()).isTrue();
        assertThat(book.absent(entry)).isNull();
        assertThat(book.drop(entry)).isFalse();
        assertThat(book.all()).isEmpty();
    }

    @Test
    void onlyEntriesWhoseLeaseHasEndedAreExpiredAndLapsingSidsGoWithThem() {
        SubscriptionBook.Entry subscribing = begin(1, "t1");
        SubscriptionBook.Entry old = begin(2, "t2");
        old.state = new SubState.Active("s2", "t2", lease(Duration.ofSeconds(-1)));
        SubscriptionBook.Entry live = begin(3, "t3");
        live.state = new SubState.Renewing("s3", "t3", lease(Duration.ofSeconds(60)), false);
        book.addLapsing(new SubscriptionBook.Lapsing(key(4), ADDRESS, "old", lease(Duration.ofSeconds(-1))));
        book.addLapsing(new SubscriptionBook.Lapsing(key(5), ADDRESS, "new", lease(Duration.ofSeconds(1))));
        assertThat(book.lapsingCount()).isEqualTo(2);
        assertThat(book.expired(clocks)).containsExactly(old);
        assertThat(book.lapsingCount()).as("the ended lapsing SID is forgotten").isEqualTo(1);
        assertThat(book.activeCount()).isEqualTo(2);
        assertThat(book.lookup("t3").orElseThrow().sid()).isEqualTo("s3");
        assertThat(book.lookup("t1").orElseThrow().sid()).isNull();
        assertThat(book.lookup("nope")).isEmpty();
        List<SubscriptionBook.Lapsing> targets = book.close(clocks,
            Deadline.after(clock.ticker(), Duration.ofSeconds(5)));
        assertThat(targets).extracting(SubscriptionBook.Lapsing::sid).containsExactlyInAnyOrder("s3", "new");
        // "s2" is an Active entry whose lease has ended: the speaker no longer holds it, so it is not unsubscribed.
        assertThat(subscribing.absent()).isFalse();
        assertThat(book.closed()).isTrue();
    }

    @Test
    void anEventOfTheActiveSidEndsTheMarkThatItsReadIsDueButAHeldOneDoesNot() {
        SubscriptionBook.Entry entry = begin(1, "t1");
        entry.lane = new Lane(8, Runnable::run, new Recorder(), false);
        entry.state = new SubState.Active("s1", "t1", lease(Duration.ofSeconds(60)));
        entry.afterRefusal = true;
        book.deliveryOf("t1", new Lane.Event("s1", 0, "<e/>"), () -> { }).orElseThrow();
        assertThat(entry.afterRefusal).isFalse();

        entry.state = new SubState.Renewing("s1", "t1", lease(Duration.ofSeconds(60)), false);
        entry.afterRefusal = true;
        book.deliveryOf("t1", new Lane.Event("other", 0, "<e/>"), () -> { }).orElseThrow();
        assertThat(entry.afterRefusal).as("held: not yet heard from").isTrue();
    }

    @Test
    void closingTheBookForgetsWhichKeysWereRefusedAndDroppingAnEntryForgetsItsKey() {
        SubscriptionBook.Entry kept = begin(1, "t1");
        SubscriptionBook.Entry dropped = begin(2, "t2");
        book.silence().refuse(kept.key);
        book.silence().refuse(dropped.key);
        book.drop(dropped);
        assertThat(book.silence().grant(dropped.key)).isFalse();
        book.close(clocks, Deadline.after(clock.ticker(), Duration.ofSeconds(5)));
        assertThat(book.silence().grant(kept.key)).isFalse();
    }

    /** What a lane's sink was told. */
    private static final class Recorder implements Lane.Sink {
        private final List<Long> applied = new ArrayList<>();

        @Override
        public void apply(Lane.Event event) {
            applied.add(event.seq());
        }

        @Override
        public void gap() {
            applied.add(-1L);
        }
    }

    private final Recorder sink = new Recorder();
    private final AtomicInteger silenceChanges = new AtomicInteger();

    private SubscriptionBook.Entry withLane(SubState state) {
        Lane lane = new Lane(8, Runnable::run, sink, false);
        lane.resolve("s");
        SubscriptionBook.Entry entry = book.begin(key(1), ADDRESS, 1, "t", lane, Duration.ofSeconds(1));
        entry.state = state;
        return entry;
    }

    private Optional<Runnable> deliver(String sid, long seq) {
        return book.deliveryOf("t", new Lane.Event(sid, seq, "<e:propertyset/>"), silenceChanges::incrementAndGet);
    }

    @Test
    void anActiveSubscriptionDeliversItsOwnSidAndRefusesAnother() {
        withLane(new SubState.Active("s", "t", lease(Duration.ZERO)));
        assertThat(deliver("other", 0)).isEmpty();
        deliver("s", 0).orElseThrow().run();
        assertThat(sink.applied).containsExactly(0L);
    }

    @Test
    void aRenewingSubscriptionDeliversItsOwnSidAndHoldsAnotherUntilTheRenewalAnswers() {
        SubscriptionBook.Entry entry = withLane(new SubState.Renewing("s", "t", lease(Duration.ZERO), false));
        deliver("s", 0).orElseThrow().run();
        assertThat(sink.applied).containsExactly(0L);
        book.addSilent(entry.key);
        entry.notified = false;
        deliver("new", 0).orElseThrow().run();
        assertThat(sink.applied).containsExactly(0L);
        assertThat(entry.notified).isFalse();
        assertThat(book.anySilent()).isTrue();
        assertThat(silenceChanges.get()).isZero();
    }

    @Test
    void aHeldEventIsKeptByTheLaneAtOnceAndNotCountedUntilTheRenewalAdoptsItsSid() {
        SubscriptionBook.Entry entry = withLane(new SubState.Renewing("s", "t", lease(Duration.ZERO), false));
        book.addSilent(entry.key);
        entry.notified = false;
        Runnable delivery = deliver("new", 0).orElseThrow();
        assertThat(entry.notified).isFalse();
        delivery.run();
        assertThat(sink.applied).isEmpty();
        assertThat(book.anySilent()).isTrue();

        entry.state = new SubState.Active("new", "t", lease(Duration.ZERO));
        assertThat(entry.lane.adopt("new", -1, -1)).as("the adoption found the held event").isTrue();
        entry.lane.resume();
        assertThat(sink.applied).containsExactly(0L);
        assertThat(entry.notified).as("the held event was not counted by the book").isFalse();
        deliver("new", 1).orElseThrow().run();
        assertThat(entry.notified).as("the first delivery after the adoption counts").isTrue();
        assertThat(book.anySilent()).isFalse();
        assertThat(sink.applied).containsExactly(0L, 1L);
    }

    @Test
    void aSubscribingSubscriptionQueuesAnySid() {
        withLane(new SubState.Subscribing("t"));
        deliver("anything", 0).orElseThrow().run();
        assertThat(deliver("anything-else", 1)).isPresent();
    }

    @Test
    void anEventThatIsDeliveredEndsTheSilenceAndIsToldOnceOutsideTheLock() {
        SubscriptionBook.Entry entry = withLane(new SubState.Active("s", "t", lease(Duration.ZERO)));
        book.addSilent(entry.key);
        Runnable run = deliver("s", 0).orElseThrow();
        assertThat(silenceChanges.get()).isZero();
        run.run();
        assertThat(silenceChanges.get()).isEqualTo(1);
        assertThat(entry.notified).isTrue();
        assertThat(book.anySilent()).isFalse();
        deliver("s", 1).orElseThrow().run();
        assertThat(silenceChanges.get()).isEqualTo(1);
    }

    @Test
    void anUnknownTokenDeliversNothing() {
        assertThat(book.deliveryOf("nope", new Lane.Event("s", 0, ""), () -> { })).isEmpty();
    }

    @Test
    void aTokenIsPendingWhileSubscribingOrRenewingAndNotWhileActive() {
        withLane(new SubState.Subscribing("t"));
        assertThat(book.lookup("t").orElseThrow()).isEqualTo(new TokenInfo(key(1), ADDRESS, null, true));
        withLane(new SubState.Renewing("s", "t", lease(Duration.ZERO), false));
        assertThat(book.lookup("t").orElseThrow()).isEqualTo(new TokenInfo(key(1), ADDRESS, "s", true));
        withLane(new SubState.Active("s", "t", lease(Duration.ZERO)));
        assertThat(book.lookup("t").orElseThrow()).isEqualTo(new TokenInfo(key(1), ADDRESS, "s", false));
    }

    @Test
    void aRetryIsPendingOnlyUntilItsTimeAndBeginningAgainClearsIt() {
        SubscriptionBook.Entry entry = begin(1, "t1");
        assertThat(entry.retryPending()).isFalse();
        entry.retryAt = Deadline.after(clock.ticker(), Duration.ofSeconds(1));
        assertThat(entry.retryPending()).isTrue();
        clock.advance(Duration.ofSeconds(1).minusNanos(1));
        assertThat(entry.retryPending()).as("1 ns before").isTrue();
        clock.advance(Duration.ofNanos(1));
        assertThat(entry.retryPending()).as("exactly at").isFalse();
        begin(1, "t2");
        assertThat(entry.retryAt).isNull();
    }

    @Test
    void onlyAGrantedResultHasASidToUnsubscribe() {
        Unsubscriber unsubscriber = new Unsubscriber(null, book, TestTimings.normal(), Runnable::run);
        List<Runnable> after = new ArrayList<>();
        unsubscriber.ifGranted(ADDRESS, EventService.AV_TRANSPORT, new GenaResult.Failed(), after);
        unsubscriber.ifGranted(ADDRESS, EventService.AV_TRANSPORT, new GenaResult.TimedOut(), after);
        assertThat(after).isEmpty();
        unsubscriber.ifGranted(ADDRESS, EventService.AV_TRANSPORT, new GenaResult.Granted("s", 1800), after);
        assertThat(after).hasSize(1);
    }

    @Test
    void takeLapsingReturnsOnlyTheAskedKeysSidsAndLeavesTheOthersInTheBook() {
        book.addLapsing(new SubscriptionBook.Lapsing(key(1), ADDRESS, "one-a", lease(Duration.ofSeconds(60))));
        book.addLapsing(new SubscriptionBook.Lapsing(key(2), ADDRESS, "two", lease(Duration.ofSeconds(60))));
        book.addLapsing(new SubscriptionBook.Lapsing(key(1), ADDRESS, "one-b", lease(Duration.ofSeconds(60))));
        assertThat(book.takeLapsing(key(1), clocks)).extracting(SubscriptionBook.Lapsing::sid)
            .containsExactly("one-a", "one-b");
        assertThat(book.takeLapsing(key(1), clocks)).as("taken once").isEmpty();
        assertThat(book.takeLapsing(key(2), clocks)).extracting(SubscriptionBook.Lapsing::sid).containsExactly("two");
    }

    @Test
    void closingTheBookCancelsEveryTimerClosesTheLaneAndRetiresTheGeneration() {
        Lane lane = new Lane(8, Runnable::run, sink, true);
        SubscriptionBook.Entry entry = book.begin(key(1), ADDRESS, 1, "t", lane, Duration.ofSeconds(1));
        entry.state = new SubState.Active("s", "t", lease(Duration.ofSeconds(60)));
        AtomicInteger cancelled = new AtomicInteger();
        entry.renewTimer = cancelled::incrementAndGet;
        entry.initialTimer = cancelled::incrementAndGet;
        entry.retryTimer = cancelled::incrementAndGet;
        lane.offer(new Lane.Event("s", 0, "<e:propertyset/>"));
        assertThat(lane.size()).isEqualTo(1);
        long before = entry.generation;
        cancelled.set(0);
        book.addLapsing(new SubscriptionBook.Lapsing(key(2), ADDRESS, "old", lease(Duration.ofSeconds(60))));
        book.addSilent(key(3));

        book.close(clocks, Deadline.after(clock.ticker(), Duration.ofSeconds(5)));

        assertThat(cancelled).as("renew, initial and retry timers").hasValue(3);
        assertThat(lane.size()).as("the lane dropped what was queued").isZero();
        lane.offer(new Lane.Event("s", 1, "<e:propertyset/>"));
        assertThat(lane.size()).as("later events are ignored").isZero();
        assertThat(book.lookup("t")).as("the callback token is forgotten").isEmpty();
        assertThat(book.lapsingCount()).isZero();
        assertThat(book.anySilent()).isFalse();
        assertThat(entry.generation).as("a late result of the old generation no longer matches").isGreaterThan(before);
    }
}
