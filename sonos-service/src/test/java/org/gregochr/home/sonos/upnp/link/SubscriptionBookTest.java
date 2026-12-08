package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;

class SubscriptionBookTest {

    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private static final InetSocketAddress ADDRESS = new InetSocketAddress(Ip.doc(1), 1400);

    private final SubscriptionBook book = new SubscriptionBook();

    private static LinkKey key(int player) {
        return new LinkKey(FakeIds.player(player), EventService.AV_TRANSPORT);
    }

    private SubscriptionBook.Entry begin(int player, String token) {
        return book.begin(key(player), ADDRESS, 1, token, null, Duration.ofSeconds(1));
    }

    @Test
    void aLapsingSidNeverPrintsItsSid() {
        assertThat(new SubscriptionBook.Lapsing(key(1), ADDRESS, "uuid:SECRET", NOW).toString())
            .doesNotContain("SECRET").startsWith("Lapsing[");
    }

    @Test
    void everyStateKnowsItsTokenAndAbsentHasNone() {
        assertThat(SubscriptionBook.tokenOf(new SubState.Absent())).isNull();
        assertThat(SubscriptionBook.tokenOf(new SubState.Subscribing("a"))).isEqualTo("a");
        assertThat(SubscriptionBook.tokenOf(new SubState.Active("s", "b", NOW, NOW))).isEqualTo("b");
        assertThat(SubscriptionBook.tokenOf(new SubState.Renewing("s", "c", NOW, false))).isEqualTo("c");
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
        old.state = new SubState.Active("s2", "t2", NOW, NOW.minusSeconds(1));
        SubscriptionBook.Entry live = begin(3, "t3");
        live.state = new SubState.Renewing("s3", "t3", NOW.plusSeconds(60), false);
        book.addLapsing(new SubscriptionBook.Lapsing(key(4), ADDRESS, "old", NOW.minusSeconds(1)));
        book.addLapsing(new SubscriptionBook.Lapsing(key(5), ADDRESS, "new", NOW.plusSeconds(1)));
        assertThat(book.expired(NOW)).containsExactly(old);
        assertThat(book.activeCount()).isEqualTo(2);
        assertThat(book.lookup("t3").orElseThrow().sid()).isEqualTo("s3");
        assertThat(book.lookup("t1").orElseThrow().sid()).isNull();
        assertThat(book.lookup("nope")).isEmpty();
        List<SubscriptionBook.Lapsing> targets = book.close(NOW);
        assertThat(targets).extracting(SubscriptionBook.Lapsing::sid).containsExactlyInAnyOrder("s2", "s3", "new");
        assertThat(subscribing.absent()).isFalse();
        assertThat(book.closed()).isTrue();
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
        withLane(new SubState.Active("s", "t", NOW, NOW));
        assertThat(deliver("other", 0)).isEmpty();
        deliver("s", 0).orElseThrow().run();
        assertThat(sink.applied).containsExactly(0L);
    }

    @Test
    void aRenewingSubscriptionDeliversItsOwnSidAndHoldsAnotherUntilTheRenewalAnswers() {
        SubscriptionBook.Entry entry = withLane(new SubState.Renewing("s", "t", NOW, false));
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
    void aHeldEventWhoseRenewalIsAdoptedBeforeItReachesTheLaneEndsTheSilenceOfTheAdoptedSid() {
        SubscriptionBook.Entry entry = withLane(new SubState.Renewing("s", "t", NOW, false));
        book.addSilent(entry.key);
        entry.notified = false;
        // The subscription decides to hold the new SID's first event...
        Runnable delivery = deliver("new", 0).orElseThrow();
        assertThat(entry.notified).isFalse();
        // ...and before it runs, the renewal is adopted with nothing held: the event is not counted by adopt.
        entry.state = new SubState.Active("new", "t", NOW, NOW);
        assertThat(entry.lane.adopt("new")).isFalse();
        delivery.run();
        assertThat(sink.applied).containsExactly(0L);
        assertThat(entry.notified).isTrue();
        assertThat(book.anySilent()).isFalse();
        assertThat(silenceChanges.get()).isEqualTo(1);
    }

    @Test
    void aHeldEventOfAnEntryThatMovedOnBeforeItReachedTheLaneEndsNoSilence() {
        SubscriptionBook.Entry entry = withLane(new SubState.Renewing("s", "t", NOW, false));
        Runnable delivery = deliver("new", 0).orElseThrow();
        // The entry is begun again (a new generation) and the lane of the old one adopts the SID regardless.
        Lane old = entry.lane;
        old.adopt("new");
        SubscriptionBook.Entry again = book.begin(key(1), ADDRESS, 1, "t2", null, Duration.ofSeconds(1));
        again.state = new SubState.Active("new", "t2", NOW, NOW);
        book.addSilent(key(1));
        delivery.run();
        assertThat(again.notified).isFalse();
        assertThat(book.anySilent()).isTrue();
        assertThat(silenceChanges.get()).isZero();
    }

    @Test
    void aSubscribingSubscriptionQueuesAnySid() {
        withLane(new SubState.Subscribing("t"));
        deliver("anything", 0).orElseThrow().run();
        assertThat(deliver("anything-else", 1)).isPresent();
    }

    @Test
    void anEventThatIsDeliveredEndsTheSilenceAndIsToldOnceOutsideTheLock() {
        SubscriptionBook.Entry entry = withLane(new SubState.Active("s", "t", NOW, NOW));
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
        withLane(new SubState.Renewing("s", "t", NOW, false));
        assertThat(book.lookup("t").orElseThrow()).isEqualTo(new TokenInfo(key(1), ADDRESS, "s", true));
        withLane(new SubState.Active("s", "t", NOW, NOW));
        assertThat(book.lookup("t").orElseThrow()).isEqualTo(new TokenInfo(key(1), ADDRESS, "s", false));
    }

    @Test
    void aRetryIsPendingOnlyUntilItsTimeAndBeginningAgainClearsIt() {
        SubscriptionBook.Entry entry = begin(1, "t1");
        assertThat(entry.retryPending(NOW)).isFalse();
        entry.retryAt = NOW.plusSeconds(1);
        assertThat(entry.retryPending(NOW)).isTrue();
        assertThat(entry.retryPending(NOW.plusSeconds(1))).isFalse();
        begin(1, "t2");
        assertThat(entry.retryAt).isNull();
    }

    @Test
    void onlyAGrantedResultHasASidToUnsubscribe() {
        Unsubscriber unsubscriber = new Unsubscriber(null, book, new ManualClock(), TestTimings.normal(),
            Runnable::run);
        List<Runnable> after = new ArrayList<>();
        unsubscriber.ifGranted(ADDRESS, EventService.AV_TRANSPORT, new GenaResult.Failed(), after);
        unsubscriber.ifGranted(ADDRESS, EventService.AV_TRANSPORT, new GenaResult.TimedOut(), after);
        assertThat(after).isEmpty();
        unsubscriber.ifGranted(ADDRESS, EventService.AV_TRANSPORT, new GenaResult.Granted("s", 1800), after);
        assertThat(after).hasSize(1);
    }
}
