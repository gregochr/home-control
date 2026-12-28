package org.gregochr.home.platform.core.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.RecordingSubscriber;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class EventLogTest {

    private static final String EPOCH = TestData.EPOCH.toString();
    private static final Map<String, ResourceState> STATES = Map.of("rooms/lounge",
        new ResourceState("on", null, null, null));

    private final ManualScheduler scheduler = new ManualScheduler();
    private final EventLog log = new EventLog(TestData.HUE, scheduler.clock(), () -> 0L, scheduler, TestData.EPOCH);

    private List<Event> append(int count) {
        List<Event> appended = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            appended.add(log.append(EventType.STATE, "rooms/lounge", new ResourceState("v" + i, null, null, null)));
        }
        return appended;
    }

    @Test
    void appendNumbersEventsFromOneAndStampsThem() {
        scheduler.advance(Duration.ofMillis(1234));
        Event first = log.append(EventType.COMMAND, "rooms/lounge", TestData.outcome("c1"));
        Event second = log.append(EventType.OCCURRENCE, "rooms/lounge", "ring");
        assertThat(first.seq()).isEqualTo(1);
        assertThat(second.seq()).isEqualTo(2);
        assertThat(log.seq()).isEqualTo(2);
        assertThat(first.type()).isEqualTo(EventType.COMMAND);
        assertThat(first.service()).isEqualTo(TestData.HUE);
        assertThat(first.resource()).isEqualTo("rooms/lounge");
        assertThat(first.epoch()).isEqualTo(EPOCH);
        assertThat(log.epoch()).isEqualTo(EPOCH);
        assertThat(first.ts()).isEqualTo(TestData.NOW.plusMillis(1234));
        assertThat(first.data()).isEqualTo(TestData.outcome("c1"));
    }

    @Test
    void aNewLogHasSequenceZeroAndReplaysNothingFromItsOwnStart() {
        assertThat(log.seq()).isZero();
        assertThat(log.resume(EPOCH + "-0", STATES)).isEqualTo(new Resumption.Replay(List.of()));
    }

    @Test
    void replaysEverythingAfterTheLastEventId() {
        List<Event> appended = append(5);
        assertThat(log.resume(EPOCH + "-2", STATES))
            .isEqualTo(new Resumption.Replay(appended.subList(2, 5)));
    }

    @Test
    void replaysNothingWhenTheClientIsUpToDate() {
        append(5);
        assertThat(log.resume(EPOCH + "-5", STATES)).isEqualTo(new Resumption.Replay(List.of()));
    }

    @Test
    void ringHoldsExactlyOneThousandEventsSoSeqZeroStillReplaysAfterOneThousand() {
        List<Event> appended = append(EventLog.RING_CAPACITY);
        assertThat(log.resume(EPOCH + "-0", STATES)).isEqualTo(new Resumption.Replay(appended));
    }

    @Test
    void ringEvictsTheOldestOnTheThousandAndFirstSoSeqZeroNeedsASnapshot() {
        append(EventLog.RING_CAPACITY + 1);
        assertThat(log.resume(EPOCH + "-0", STATES)).isInstanceOf(Resumption.Snapshot.class);
    }

    @Test
    void replaysFromJustInsideTheRingAfterOverflow() {
        List<Event> appended = append(EventLog.RING_CAPACITY + 500);
        Resumption.Replay replay = (Resumption.Replay) log.resume(EPOCH + "-500", STATES);
        assertThat(replay.events()).hasSize(EventLog.RING_CAPACITY);
        assertThat(replay.events()).isEqualTo(appended.subList(500, appended.size()));
        assertThat(replay.events().get(0).seq()).isEqualTo(501);
        assertThat(replay.events().get(EventLog.RING_CAPACITY - 1).seq()).isEqualTo(1500);
    }

    @Test
    void sendsASnapshotFromJustOutsideTheRingAfterOverflow() {
        append(EventLog.RING_CAPACITY + 500);
        assertThat(log.resume(EPOCH + "-499", STATES)).isInstanceOf(Resumption.Snapshot.class);
        assertThat(log.resume(EPOCH + "-1", STATES)).isInstanceOf(Resumption.Snapshot.class);
    }

    @Test
    void neverReplaysPartOfTheMissedEvents() {
        append(EventLog.RING_CAPACITY + 10);
        Resumption outside = log.resume(EPOCH + "-9", STATES);
        assertThat(outside).isInstanceOf(Resumption.Snapshot.class);
        Event snapshot = ((Resumption.Snapshot) outside).event();
        assertThat(snapshot.seq()).isEqualTo(EventLog.RING_CAPACITY + 10);
    }

    @Test
    void aSeqAheadOfTheServiceGetsASnapshot() {
        append(5);
        assertThat(log.resume(EPOCH + "-6", STATES)).isInstanceOf(Resumption.Snapshot.class);
        assertThat(log.resume(EPOCH + "-5000000000", STATES)).isInstanceOf(Resumption.Snapshot.class);
    }

    @Test
    void anotherEpochGetsASnapshotEvenWithAValidSeq() {
        append(5);
        assertThat(log.resume("11111111-4e5f-4a6b-8c7d-9e0f1a2b3c4d-3", STATES))
            .isInstanceOf(Resumption.Snapshot.class);
        assertThat(log.resume("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4e-3", STATES))
            .isInstanceOf(Resumption.Snapshot.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"garbage", "-", "-3", "3", "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d",
        "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d-", "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d-x",
        "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d--1", "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d-1-2",
        "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d-99999999999999999999"})
    void aMalformedIdGetsASnapshot(String lastEventId) {
        append(5);
        assertThat(log.resume(lastEventId, STATES)).isInstanceOf(Resumption.Snapshot.class);
    }

    @Test
    void theSnapshotCarriesTheCurrentSeqTheEpochAndEveryState() {
        append(3);
        Resumption.Snapshot snapshot = (Resumption.Snapshot) log.resume(null, STATES);
        Event event = snapshot.event();
        assertThat(event.type()).isEqualTo(EventType.SNAPSHOT);
        assertThat(event.resource()).isNull();
        assertThat(event.seq()).isEqualTo(3);
        assertThat(event.epoch()).isEqualTo(EPOCH);
        assertThat(event.service()).isEqualTo(TestData.HUE);
        assertThat(event.data()).isEqualTo(new SnapshotData(STATES));
        assertThat(log.seq()).isEqualTo(3);
    }

    @Test
    void subscribingOpensWithTheSnapshotThenDeliversLaterEventsInOrder() {
        append(2);
        RecordingSubscriber sink = new RecordingSubscriber();
        log.subscribe(null, STATES, sink, one -> { }).start();
        Event later = log.append(EventType.STATE, "rooms/lounge", new ResourceState("later", null, null, null));
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.events()).hasSize(2));
        assertThat(sink.events().get(0).type()).isEqualTo(EventType.SNAPSHOT);
        assertThat(sink.events().get(0).seq()).isEqualTo(2);
        assertThat(sink.events().get(1)).isEqualTo(later);
        assertThat(log.subscriberCount()).isEqualTo(1);
    }

    @Test
    void subscribingWithAValidIdOpensWithTheReplay() {
        List<Event> appended = append(4);
        RecordingSubscriber sink = new RecordingSubscriber();
        log.subscribe(EPOCH + "-2", STATES, sink, one -> { }).start();
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.events()).hasSize(2));
        assertThat(sink.events()).isEqualTo(appended.subList(2, 4));
    }

    @Test
    void aFullRingReplayDoesNotOverflowTheSubscriberQueue() {
        List<Event> appended = append(EventLog.RING_CAPACITY);
        RecordingSubscriber sink = new RecordingSubscriber();
        Subscriber subscriber = log.subscribe(EPOCH + "-0", STATES, sink, one -> { });
        subscriber.start();
        await().atMost(PATIENCE)
            .untilAsserted(() -> assertThat(sink.events()).hasSize(EventLog.RING_CAPACITY));
        assertThat(sink.events()).isEqualTo(appended);
        assertThat(subscriber.isClosed()).isFalse();
    }

    @Test
    void thirtyTwoSubscribersFitAndTheThirtyThirdIsRefused() {
        List<Subscriber> subscribers = new ArrayList<>();
        for (int i = 0; i < EventLog.MAX_SUBSCRIBERS; i++) {
            subscribers.add(log.subscribe(null, STATES, new RecordingSubscriber(), one -> { }));
        }
        assertThat(log.subscriberCount()).isEqualTo(32);
        assertThatThrownBy(() -> log.subscribe(null, STATES, new RecordingSubscriber(), one -> { }))
            .isInstanceOfSatisfying(CommandRejectedException.class, e -> {
                assertThat(e.problem().type()).isEqualTo(ProblemType.SUBSCRIBER_LIMIT);
                assertThat(e.problem().status()).isEqualTo(503);
                assertThat(e.problem().title()).isEqualTo("Too many subscribers");
                assertThat(e.problem().detail())
                    .isEqualTo("At most 32 clients can follow the event stream at once");
            });
        assertThat(log.subscriberCount()).isEqualTo(32);

        subscribers.get(7).close();
        assertThat(log.subscriberCount()).isEqualTo(31);
        subscribers.add(log.subscribe(null, STATES, new RecordingSubscriber(), one -> { }));
        assertThat(log.subscriberCount()).isEqualTo(32);
        subscribers.forEach(Subscriber::close);
        assertThat(log.subscriberCount()).isZero();
    }
}
