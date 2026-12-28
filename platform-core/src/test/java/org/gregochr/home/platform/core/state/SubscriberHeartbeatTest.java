package org.gregochr.home.platform.core.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.RecordingSubscriber;
import org.gregochr.home.platform.core.time.Ticker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The time a heartbeat says, and what a replaced state event does to the heartbeats queued behind it. */
class SubscriberHeartbeatTest {

    private final ManualScheduler scheduler = new ManualScheduler();
    private final RecordingSubscriber sink = new RecordingSubscriber();
    private final List<Subscriber> released = new ArrayList<>();

    @AfterEach
    void releaseAnyHeldSink() {
        sink.release();
    }

    private Subscriber subscriber(Event... opening) {
        return new Subscriber(sink, Ticker.forClock(scheduler.clock()), scheduler, released::add,
            one -> one.heartbeat(scheduler.clock().instant()),
            new Subscriber.Opening(List.of(opening), scheduler.clock().instant()));
    }

    private static Subscriber.EventEntry entry(Event event) {
        return new Subscriber.EventEntry(event);
    }

    @Test
    void aHeartbeatWrittenLateStillSaysWhenItWasQueued() throws InterruptedException {
        sink.hold();
        Instant opened = scheduler.clock().instant();
        Subscriber subscriber = subscriber();
        subscriber.start();
        assertThat(sink.awaitDeliveryStarted()).isTrue();
        scheduler.advance(Duration.ofSeconds(15));
        Instant queued = scheduler.clock().instant();
        scheduler.advance(Duration.ofSeconds(10));

        sink.release();

        await().atMost(PATIENCE).untilAsserted(
            () -> assertThat(sink.heartbeatTimes()).containsExactly(opened, queued));
    }

    @Test
    void theOpeningHeartbeatSaysWhenTheOpeningEventsWereTakenNotWhenItStarted() {
        Instant taken = scheduler.clock().instant();
        Subscriber subscriber = subscriber(TestData.stateEvent(1, "a"));
        scheduler.advance(Duration.ofSeconds(5));
        subscriber.offer(TestData.stateEvent(2, "b"));

        subscriber.start();

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.delivered()).hasSize(3));
        assertThat(sink.delivered().get(1)).isEqualTo(RecordingSubscriber.HEARTBEAT);
        assertThat(sink.heartbeatTimes()).containsExactly(taken);
    }

    @Test
    void aReplacedStateEventTakesTheHeartbeatsBehindItAndNoOthers() {
        Subscriber subscriber = subscriber();
        Instant first = scheduler.clock().instant();
        subscriber.offer(TestData.stateEvent(1, "other"));
        subscriber.heartbeat(first);
        Event replaced = TestData.stateEvent(2, "a");
        subscriber.offer(replaced);
        subscriber.heartbeat(first.plusSeconds(1));
        Event kept = TestData.stateEvent(3, "b");
        subscriber.offer(kept);
        subscriber.heartbeat(first.plusSeconds(2));
        Event newer = TestData.stateEvent(4, "a");

        subscriber.offer(newer);

        assertThat(subscriber.pending()).containsExactly(entry(TestData.stateEvent(1, "other")),
            new Subscriber.HeartbeatEntry(first), entry(kept), entry(newer));
    }
}
