package org.gregochr.home.platform.core.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;
import static org.gregochr.home.platform.core.testing.TestPatience.SOCKET_SECONDS;

import java.time.Instant;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.RecordingSubscriber;
import org.gregochr.home.platform.core.time.Ticker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SubscriberTest {

    private final ManualScheduler scheduler = new ManualScheduler();
    private final RecordingSubscriber sink = new RecordingSubscriber();
    private final List<Subscriber> released = new ArrayList<>();

    @AfterEach
    void releaseAnyHeldSink() {
        sink.release();
    }

    private Subscriber subscriber(Event... opening) {
        return new Subscriber(sink, Ticker.forClock(scheduler.clock()), scheduler, released::add, this::beat,
            opening(opening));
    }

    private Subscriber.Opening opening(Event... events) {
        return new Subscriber.Opening(List.of(events), scheduler.clock().instant());
    }

    private void beat(Subscriber subscriber) {
        subscriber.heartbeat(scheduler.clock().instant());
    }

    private static Subscriber.EventEntry entry(Event event) {
        return new Subscriber.EventEntry(event);
    }

    @Test
    void aStateEventReplacesThePendingOneForTheSameResourceAndMovesToTheTail() {
        Subscriber subscriber = subscriber();
        Event lounge1 = TestData.stateEvent(1, "lounge");
        Event kitchen = TestData.stateEvent(2, "kitchen");
        Event lounge2 = TestData.stateEvent(3, "lounge");
        subscriber.offer(lounge1);
        subscriber.offer(kitchen);
        subscriber.offer(lounge2);
        assertThat(subscriber.pending()).containsExactly(entry(kitchen), entry(lounge2));
    }

    @Test
    void stateEventsForDifferentResourcesAreKept() {
        Subscriber subscriber = subscriber();
        Event lounge = TestData.stateEvent(1, "lounge");
        Event kitchen = TestData.stateEvent(2, "kitchen");
        subscriber.offer(lounge);
        subscriber.offer(kitchen);
        assertThat(subscriber.pending()).containsExactly(entry(lounge), entry(kitchen));
    }

    @Test
    void otherEventTypesAreNeverCoalescedAndDoNotReplaceStateEvents() {
        Subscriber subscriber = subscriber();
        Event state = TestData.stateEvent(1, "lounge");
        Event command1 = TestData.event(EventType.COMMAND, 2, "rooms/lounge", TestData.outcome("c1"));
        Event command2 = TestData.event(EventType.COMMAND, 3, "rooms/lounge", TestData.outcome("c2"));
        Event ring1 = TestData.event(EventType.OCCURRENCE, 4, "rooms/lounge", "ring");
        Event ring2 = TestData.event(EventType.OCCURRENCE, 5, "rooms/lounge", "ring");
        for (Event event : List.of(state, command1, command2, ring1, ring2)) {
            subscriber.offer(event);
        }
        assertThat(subscriber.pending()).containsExactly(entry(state), entry(command1), entry(command2),
            entry(ring1), entry(ring2));
    }

    @Test
    void aStateEventDoesNotReplaceACommandEventForTheSameResource() {
        Subscriber subscriber = subscriber();
        Event command = TestData.event(EventType.COMMAND, 1, "rooms/lounge", TestData.outcome("c1"));
        Event state = TestData.stateEvent(2, "lounge");
        subscriber.offer(command);
        subscriber.offer(state);
        assertThat(subscriber.pending()).containsExactly(entry(command), entry(state));
    }

    @Test
    void aQueueOfExactlyTwoHundredAndFiftySixEntriesIsNotFull() {
        Subscriber subscriber = subscriber();
        for (int i = 0; i < Subscriber.QUEUE_CAPACITY; i++) {
            subscriber.offer(TestData.stateEvent(i + 1, "r" + i));
        }
        assertThat(subscriber.pending()).hasSize(256);
        assertThat(subscriber.isClosed()).isFalse();
        assertThat(released).isEmpty();
    }

    @Test
    void theTwoHundredAndFiftySeventhEntryClosesTheSubscriber() {
        Subscriber subscriber = subscriber();
        for (int i = 0; i < Subscriber.QUEUE_CAPACITY; i++) {
            subscriber.offer(TestData.stateEvent(i + 1, "r" + i));
        }
        subscriber.offer(TestData.stateEvent(257, "overflow"));
        assertThat(subscriber.isClosed()).isTrue();
        assertThat(released).containsExactly(subscriber);
        assertThat(subscriber.pending()).isEmpty();
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.closeCalls()).isEqualTo(1));
    }

    @Test
    void aCoalescedEventAtCapacityDoesNotOverflow() {
        Subscriber subscriber = subscriber();
        for (int i = 0; i < Subscriber.QUEUE_CAPACITY; i++) {
            subscriber.offer(TestData.stateEvent(i + 1, "r" + i));
        }
        Event again = TestData.stateEvent(257, "r0");
        subscriber.offer(again);
        assertThat(subscriber.isClosed()).isFalse();
        assertThat(subscriber.pending()).hasSize(256);
        assertThat(subscriber.pending().get(255)).isEqualTo(entry(again));
        assertThat(subscriber.pending().get(0)).isEqualTo(entry(TestData.stateEvent(2, "r1")));
    }

    @Test
    void heartbeatsCountTowardsCapacityToo() {
        Subscriber subscriber = subscriber();
        for (int i = 0; i < Subscriber.QUEUE_CAPACITY - 1; i++) {
            subscriber.offer(TestData.stateEvent(i + 1, "r" + i));
        }
        beat(subscriber);
        assertThat(subscriber.pending()).hasSize(256);
        assertThat(subscriber.isClosed()).isFalse();
        beat(subscriber);
        assertThat(subscriber.isClosed()).isTrue();
    }

    @Test
    void openingEventsDoNotCountTowardsCapacity() {
        Event[] opening = new Event[Subscriber.QUEUE_CAPACITY + 100];
        for (int i = 0; i < opening.length; i++) {
            opening[i] = TestData.stateEvent(i + 1, "r" + i);
        }
        Subscriber subscriber = subscriber(opening);
        Event live = TestData.stateEvent(1000, "live");
        subscriber.offer(live);
        assertThat(subscriber.isClosed()).isFalse();
        subscriber.start();
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.events()).hasSize(opening.length + 1));
        assertThat(sink.events().get(opening.length)).isEqualTo(live);
        assertThat(sink.events().subList(0, opening.length)).containsExactly(opening);
    }

    @Test
    void deliversInOrderWithHeartbeatsBetweenTheEventsTheyFollowed() {
        sink.hold();
        Subscriber subscriber = subscriber();
        subscriber.start();
        Event first = TestData.stateEvent(1, "a");
        subscriber.offer(first);
        awaitStarted();
        Event second = TestData.stateEvent(2, "b");
        Event third = TestData.stateEvent(3, "c");
        subscriber.offer(second);
        beat(subscriber);
        subscriber.offer(third);
        sink.release();
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.delivered()).hasSize(5));
        assertThat(sink.delivered()).containsExactly(RecordingSubscriber.HEARTBEAT, first, second,
            RecordingSubscriber.HEARTBEAT, third);
    }

    @Test
    void opensTheStreamWithAHeartbeatBehindTheOpeningEventsAndAheadOfLiveOnes() {
        Event opening1 = TestData.stateEvent(1, "a");
        Event opening2 = TestData.stateEvent(2, "b");
        Event live = TestData.stateEvent(3, "c");
        Subscriber subscriber = subscriber(opening1, opening2);
        subscriber.offer(live);

        subscriber.start();

        // The clock never moves, so this heartbeat is not the periodic one.
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.delivered()).containsExactly(opening1,
            opening2, RecordingSubscriber.HEARTBEAT, live));
    }

    @Test
    void aResumeThatMissedNothingStillGetsAHeartbeatAtOnce() {
        subscriber().start();

        await().atMost(PATIENCE).untilAsserted(
            () -> assertThat(sink.delivered()).containsExactly(RecordingSubscriber.HEARTBEAT));
    }

    @Test
    void theOpeningHeartbeatDoesNotCountTowardsCapacity() {
        Subscriber subscriber = subscriber();
        for (int i = 0; i < Subscriber.QUEUE_CAPACITY; i++) {
            subscriber.offer(TestData.stateEvent(i + 1, "r" + i));
        }

        subscriber.start();

        assertThat(subscriber.isClosed()).isFalse();
        await().atMost(PATIENCE).untilAsserted(
            () -> assertThat(sink.delivered()).hasSize(Subscriber.QUEUE_CAPACITY + 1));
    }

    @Test
    void queuesAHeartbeatEveryFifteenSecondsAndNotBefore() {
        Subscriber subscriber = subscriber();
        subscriber.start();
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.delivered()).hasSize(1));
        scheduler.advance(Duration.ofMillis(14_999));
        assertThat(subscriber.pending()).isEmpty();
        assertThat(sink.delivered()).hasSize(1);
        scheduler.advance(Duration.ofMillis(1));
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.delivered()).hasSize(2));
        scheduler.advance(Duration.ofSeconds(15));
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.delivered()).hasSize(3));
        assertThat(sink.delivered()).containsOnly(RecordingSubscriber.HEARTBEAT);
        assertThat(subscriber.isClosed()).isFalse();
    }

    @Test
    void anIdleSubscriberIsNeverClosedByTheStallCheck() {
        Subscriber subscriber = subscriber();
        subscriber.start();
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.heartbeats()).isEqualTo(1));
        // One heartbeat interval at a time, each delivered before time moves on, so the real sender thread never
        // lags the manual clock far enough for the stall check to see a stall.
        for (int heartbeat = 1; heartbeat <= 40; heartbeat++) {
            scheduler.advance(Duration.ofSeconds(15));
            long expected = heartbeat + 1L;
            await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.heartbeats()).isEqualTo(expected));
        }
        assertThat(subscriber.isClosed()).isFalse();
    }

    @Test
    void aSinkBlockedForTwentyNineSecondsIsKept() {
        sink.hold();
        Subscriber subscriber = subscriber();
        subscriber.start();
        subscriber.offer(TestData.stateEvent(1, "a"));
        awaitStarted();
        scheduler.advance(Duration.ofSeconds(29));
        assertThat(subscriber.isClosed()).isFalse();
        assertThat(released).isEmpty();
    }

    @Test
    void aSinkBlockedForExactlyThirtySecondsClosesTheSubscriber() {
        sink.hold();
        Subscriber subscriber = subscriber();
        subscriber.start();
        subscriber.offer(TestData.stateEvent(1, "a"));
        awaitStarted();
        scheduler.advance(Duration.ofSeconds(29));
        assertThat(subscriber.isClosed()).isFalse();
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(subscriber.isClosed()).isTrue();
        assertThat(released).containsExactly(subscriber);
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.closeCalls()).isEqualTo(1));
    }

    private Subscriber stalledOn(ManualTicker ticker) {
        sink.hold();
        Subscriber subscriber = new Subscriber(sink, ticker, scheduler, released::add, this::beat, opening());
        subscriber.start();
        subscriber.offer(TestData.stateEvent(1, "a"));
        awaitStarted();
        return subscriber;
    }

    @Test
    void aStallIsTimedOnTheTickerSoAWallClockStepForwardsDoesNotCloseAHealthySubscriber() {
        ManualTicker ticker = new ManualTicker();
        Subscriber subscriber = stalledOn(ticker);

        scheduler.clock().jumpTo(scheduler.clock().instant().plus(Duration.ofMinutes(10)));
        ticker.advance(Duration.ofSeconds(29));
        scheduler.advance(Duration.ofSeconds(1));

        assertThat(subscriber.isClosed()).isFalse();
        assertThat(released).isEmpty();
    }

    @Test
    void aStallIsTimedOnTheTickerSoAWallClockStepBackwardsCannotKeepAStalledSubscriberOpen() {
        ManualTicker ticker = new ManualTicker();
        Subscriber subscriber = stalledOn(ticker);

        scheduler.clock().jumpTo(scheduler.clock().instant().minus(Duration.ofMinutes(10)));
        ticker.advance(Duration.ofSeconds(30));
        scheduler.advance(Duration.ofMinutes(10).plusSeconds(1));

        assertThat(subscriber.isClosed()).isTrue();
        assertThat(released).containsExactly(subscriber);
    }

    @Test
    void theSlotIsReleasedBeforeTheSinkIsClosed() {
        AtomicBoolean slotReleasedWhenSinkClosed = new AtomicBoolean();
        AtomicBoolean closedOnTheCallingThread = new AtomicBoolean();
        Thread caller = Thread.currentThread();
        sink.onClose(() -> {
            slotReleasedWhenSinkClosed.set(!released.isEmpty());
            closedOnTheCallingThread.set(Thread.currentThread() == caller);
        });
        Subscriber subscriber = subscriber();
        subscriber.close();
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.closeCalls()).isEqualTo(1));
        assertThat(slotReleasedWhenSinkClosed).isTrue();
        assertThat(closedOnTheCallingThread).isFalse();
    }

    @Test
    void closingTheSinkRunsOnAVirtualThread() {
        AtomicBoolean virtual = new AtomicBoolean();
        sink.onClose(() -> virtual.set(Thread.currentThread().isVirtual()));
        subscriber().close();
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.closeCalls()).isEqualTo(1));
        assertThat(virtual).isTrue();
    }

    @Test
    void aSinkThatBlocksItsCloseDoesNotBlockTheSchedulerThatClosedIt() {
        CountDownLatch closeGate = new CountDownLatch(1);
        sink.hold();
        sink.onClose(() -> {
            try {
                closeGate.await(SOCKET_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        Subscriber subscriber = subscriber();
        subscriber.start();
        subscriber.offer(TestData.stateEvent(1, "a"));
        awaitStarted();
        scheduler.advance(Duration.ofSeconds(30));
        assertThat(subscriber.isClosed()).isTrue();
        assertThat(released).containsExactly(subscriber);
        assertThat(sink.closeCalls()).isZero();
        closeGate.countDown();
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.closeCalls()).isEqualTo(1));
    }

    @Test
    void aFailedDeliveryClosesTheSubscriber() {
        sink.failSends(true);
        Subscriber subscriber = subscriber();
        subscriber.start();
        subscriber.offer(TestData.stateEvent(1, "a"));
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(subscriber.isClosed()).isTrue());
        assertThat(released).containsExactly(subscriber);
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.closeCalls()).isEqualTo(1));
        assertThat(sink.delivered()).isEmpty();
    }

    @Test
    void aSinkThatThrowsAtRunTimeClosesTheSubscriberToo() {
        AtomicInteger sent = new AtomicInteger();
        SubscriberSink broken = new SubscriberSink() {
            @Override
            public void send(Event event) {
                sent.incrementAndGet();
                throw new IllegalStateException("boom");
            }

            @Override
            public void sendHeartbeat(Instant at) {
                // the opening heartbeat goes through, so the failure tested is that of an event
            }

            @Override
            public void close() {
                sent.addAndGet(100);
            }
        };
        Subscriber subscriber = new Subscriber(broken, Ticker.forClock(scheduler.clock()), scheduler, released::add,
            this::beat, opening());
        subscriber.start();
        subscriber.offer(TestData.stateEvent(1, "a"));
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sent).hasValue(101));
        assertThat(subscriber.isClosed()).isTrue();
    }

    @Test
    void closeIsIdempotentAndStopsTheTimers() {
        Subscriber subscriber = subscriber();
        subscriber.start();
        assertThat(scheduler.pendingTasks()).isEqualTo(2);
        subscriber.close();
        subscriber.close();
        assertThat(released).containsExactly(subscriber);
        assertThat(scheduler.pendingTasks()).isZero();
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.closeCalls()).isEqualTo(1));
    }

    @Test
    void aClosedSubscriberIgnoresEventsAndHeartbeatsAndNeverStarts() {
        Subscriber subscriber = subscriber();
        subscriber.close();
        subscriber.offer(TestData.stateEvent(1, "a"));
        beat(subscriber);
        subscriber.start();
        assertThat(subscriber.pending()).isEmpty();
        assertThat(scheduler.pendingTasks()).isZero();
        assertThat(sink.delivered()).isEmpty();
    }

    @Test
    void aSinkThatFailsToCloseIsTolerated() {
        AtomicBoolean attempted = new AtomicBoolean();
        sink.onClose(() -> {
            attempted.set(true);
            throw new IllegalStateException("cannot close");
        });
        subscriber().close();
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(attempted).isTrue());
    }

    @Test
    void closingWhileTheSenderWaitsStopsTheSender() {
        Subscriber subscriber = subscriber();
        subscriber.start();
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.heartbeats()).isEqualTo(1));
        subscriber.close();
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.closeCalls()).isEqualTo(1));
        assertThat(sink.delivered()).containsExactly(RecordingSubscriber.HEARTBEAT);
    }

    private void awaitStarted() {
        await().atMost(PATIENCE).until(() -> {
            try {
                return sink.awaitDeliveryStarted();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        });
    }
}
