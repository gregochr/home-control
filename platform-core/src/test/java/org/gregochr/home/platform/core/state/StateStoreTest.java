package org.gregochr.home.platform.core.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.RecordingSubscriber;
import org.junit.jupiter.api.Test;

class StateStoreTest {

    private final ManualScheduler scheduler = new ManualScheduler();
    private final StateStore store = new StateStore(TestData.HUE, scheduler.clock(), scheduler, TestData.EPOCH);
    private final ResourceId lounge = TestData.room("lounge");

    @Test
    void aFirstUpdateStoresTheStateAndEmitsOneStateEvent() {
        RecordingSubscriber sink = new RecordingSubscriber();
        store.subscribe(null, sink);
        ResourceState after = store.update(lounge, state -> state.withReported("on"));
        assertThat(after).isEqualTo(new ResourceState("on", null, null, null));
        assertThat(store.get(lounge)).isEqualTo(after);
        assertThat(store.seq()).isEqualTo(1);
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.events()).hasSize(2));
        Event event = sink.events().get(1);
        assertThat(event.type()).isEqualTo(EventType.STATE);
        assertThat(event.resource()).isEqualTo("rooms/lounge");
        assertThat(event.seq()).isEqualTo(1);
        assertThat(event.data()).isEqualTo(after);
    }

    @Test
    void anUpdateThatLeavesTheStateEqualEmitsNothing() {
        store.update(lounge, state -> state.withReported(Map.of("title", "Today")));
        assertThat(store.seq()).isEqualTo(1);
        store.update(lounge, state -> state.withReported(Map.of("title", "Today")));
        store.update(lounge, state -> state);
        assertThat(store.seq()).isEqualTo(1);
    }

    @Test
    void anUpdateThatChangesAnyPartEmits() {
        store.update(lounge, state -> state.withReported("on"));
        store.update(lounge, state -> state.withReported("off"));
        assertThat(store.seq()).isEqualTo(2);
        store.update(lounge, state -> state.withDesired(Map.of("power", true)));
        assertThat(store.seq()).isEqualTo(3);
        store.update(lounge, state -> state.withDesired(Map.of("power", false)));
        assertThat(store.seq()).isEqualTo(4);
        store.update(lounge, state -> state.withPendingCommandId("c1"));
        assertThat(store.seq()).isEqualTo(5);
        store.update(lounge, state -> state.withPendingCommandId("c2"));
        assertThat(store.seq()).isEqualTo(6);
        store.update(lounge, state -> state.withPendingCommandId(null).withDesired(null));
        assertThat(store.seq()).isEqualTo(7);
        assertThat(store.get(lounge)).isEqualTo(new ResourceState("off", null, null, null));
    }

    @Test
    void anUnknownResourceStartsEmptyAndItsFirstEmptyUpdateIsAnnouncedOnceNotRepeated() {
        assertThat(store.get(lounge)).isEqualTo(ResourceState.EMPTY);
        assertThat(store.seq()).isZero();
        store.update(lounge, state -> state);
        assertThat(store.seq()).isEqualTo(1);
        store.update(lounge, state -> state);
        assertThat(store.seq()).isEqualTo(1);
        assertThat(store.get(lounge)).isEqualTo(ResourceState.EMPTY);
    }

    @Test
    void aResourceFirstSeenAfterASubscriberSubscribedIsAnnouncedToIt() {
        RecordingSubscriber sink = new RecordingSubscriber();
        store.subscribe(null, sink);

        store.update(lounge, state -> state);

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.events()).hasSize(2));
        Event announced = sink.events().get(1);
        assertThat(announced.type()).isEqualTo(EventType.STATE);
        assertThat(announced.resource()).isEqualTo("rooms/lounge");
        assertThat(announced.data()).isEqualTo(ResourceState.EMPTY);
        assertThat(store.snapshot()).containsOnlyKeys("rooms/lounge");
    }

    @Test
    void aSecondResourceIsAnnouncedToo() {
        ResourceId kitchen = TestData.room("kitchen");
        store.update(lounge, state -> state.withReported("on"));
        RecordingSubscriber sink = new RecordingSubscriber();
        store.subscribe(null, sink);

        store.update(kitchen, state -> state);

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.events()).hasSize(2));
        assertThat(sink.events().get(1).resource()).isEqualTo("rooms/kitchen");
    }

    @Test
    void theFunctionSeesTheCurrentState() {
        store.update(lounge, state -> state.withReported(1));
        List<ResourceState> seen = new ArrayList<>();
        store.update(lounge, state -> {
            seen.add(state);
            return state.withReported(2);
        });
        assertThat(seen).containsExactly(new ResourceState(1, null, null, null));
    }

    @Test
    void aFunctionThatReturnsNullIsRejectedAndChangesNothing() {
        store.update(lounge, state -> state.withReported("on"));
        assertThatNullPointerException().isThrownBy(() -> store.update(lounge, state -> null))
            .withMessage("new state");
        assertThat(store.get(lounge)).isEqualTo(new ResourceState("on", null, null, null));
        assertThat(store.seq()).isEqualTo(1);
    }

    @Test
    void aFunctionThatThrowsReleasesTheLock() {
        assertThatThrownBy(() -> store.update(lounge, state -> {
            throw new IllegalStateException("bug");
        })).isInstanceOf(IllegalStateException.class);
        store.update(lounge, state -> state.withReported("on"));
        assertThat(store.seq()).isEqualTo(1);
    }

    @Test
    void refusesAResourceOfAnotherService() {
        ResourceId sonosRoom = new ResourceId(ResourceKey.of("sonos"), ResourceKind.of("rooms"),
            ResourceKey.of("lounge"));
        assertThatIllegalArgumentException().isThrownBy(() -> store.update(sonosRoom, state -> state))
            .withMessage("Resource sonos:rooms/lounge does not belong to service hue");
        assertThatIllegalArgumentException()
            .isThrownBy(() -> store.publishCommand(sonosRoom, TestData.outcome("c1")))
            .withMessage("Resource sonos:rooms/lounge does not belong to service hue");
        assertThatIllegalArgumentException().isThrownBy(() -> store.publishOccurrence(sonosRoom, "ring"));
    }

    /**
     * The heartbeat comes due while an update holds the store's lock. It takes that lock for its time and its place,
     * so it goes behind the event, and says a time no earlier than the event's.
     */
    @Test
    void aHeartbeatDueWhileAnEventIsBeingMadeGoesBehindIt() throws Exception {
        RecordingSubscriber sink = new RecordingSubscriber();
        store.subscribe(null, sink);
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.delivered()).hasSize(2));
        CountDownLatch making = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread updating = Thread.ofPlatform().start(() -> store.update(lounge, before -> {
            making.countDown();
            try {
                assertThat(release.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return before.withReported("on");
        }));
        assertThat(making.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        Thread beating = Thread.ofPlatform().start(() -> scheduler.advance(Duration.ofSeconds(15)));
        // Without the lock the heartbeat is queued at once and the thread ends, which the assertions below then show.
        await().atMost(PATIENCE).until(
            () -> beating.getState() == Thread.State.WAITING || !beating.isAlive());

        release.countDown();
        updating.join(PATIENCE);
        beating.join(PATIENCE);

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.delivered()).hasSize(4));
        assertThat(sink.delivered().get(2)).isInstanceOf(Event.class);
        assertThat(sink.delivered().get(3)).isEqualTo(RecordingSubscriber.HEARTBEAT);
        assertThat(sink.heartbeatTimes().get(1)).isAfterOrEqualTo(((Event) sink.delivered().get(2)).ts());
    }

    @Test
    void aResumedStreamsHeartbeatIsBehindTheReplayAndNoEarlierThanIt() {
        store.update(lounge, state -> state.withReported("on"));
        store.update(lounge, state -> state.withReported("off"));
        scheduler.advance(Duration.ofSeconds(5));
        RecordingSubscriber sink = new RecordingSubscriber();

        store.subscribe(store.epoch() + "-1", sink);

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.delivered()).hasSize(2));
        assertThat(sink.delivered().get(1)).isEqualTo(RecordingSubscriber.HEARTBEAT);
        assertThat(sink.heartbeatTimes()).containsExactly(scheduler.clock().instant());
    }

    @Test
    void publishesCommandAndOccurrenceEventsInSequence() {
        RecordingSubscriber sink = new RecordingSubscriber();
        store.subscribe(null, sink);
        store.update(lounge, state -> state.withReported("on"));
        store.publishCommand(lounge, TestData.outcome("c1"));
        store.publishOccurrence(lounge, "ring");
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.events()).hasSize(4));
        List<Event> events = sink.events();
        assertThat(events).extracting(Event::type).containsExactly(EventType.SNAPSHOT, EventType.STATE,
            EventType.COMMAND, EventType.OCCURRENCE);
        assertThat(events).extracting(Event::seq).containsExactly(0L, 1L, 2L, 3L);
        assertThat(events.get(2).data()).isEqualTo(TestData.outcome("c1"));
        assertThat(events.get(2).resource()).isEqualTo("rooms/lounge");
        assertThat(events.get(3).data()).isEqualTo("ring");
    }

    @Test
    void theSnapshotHoldsEveryResourceKeyedByPath() {
        store.update(lounge, state -> state.withReported("on"));
        store.update(TestData.room("kitchen"), state -> state.withReported("off"));
        RecordingSubscriber sink = new RecordingSubscriber();
        store.subscribe(null, sink);
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.events()).hasSize(1));
        Event snapshot = sink.events().get(0);
        assertThat(snapshot.type()).isEqualTo(EventType.SNAPSHOT);
        assertThat(snapshot.seq()).isEqualTo(2);
        assertThat(((SnapshotData) snapshot.data()).resources()).containsExactly(
            Map.entry("rooms/kitchen", new ResourceState("off", null, null, null)),
            Map.entry("rooms/lounge", new ResourceState("on", null, null, null)));
    }

    @Test
    void theSnapshotMethodReturnsACopyKeyedByPathInPathOrder() {
        assertThat(store.snapshot()).isEmpty();
        store.update(lounge, state -> state.withReported("on"));
        store.update(TestData.room("kitchen"), state -> state.withReported("off"));

        Map<String, ResourceState> copy = store.snapshot();

        assertThat(copy).containsExactly(
            Map.entry("rooms/kitchen", new ResourceState("off", null, null, null)),
            Map.entry("rooms/lounge", new ResourceState("on", null, null, null)));
        store.update(lounge, state -> state.withReported("changed"));
        assertThat(copy.get("rooms/lounge").reported()).isEqualTo("on");
    }

    @Test
    void resumingFromTheLatestIdReplaysNothingAndThenFollowsTheStream() {
        store.update(lounge, state -> state.withReported("on"));
        RecordingSubscriber sink = new RecordingSubscriber();
        store.subscribe(store.epoch() + "-1", sink);
        store.update(lounge, state -> state.withReported("off"));
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.events()).hasSize(1));
        assertThat(sink.events().get(0).seq()).isEqualTo(2);
    }

    @Test
    void subscribingBeyondTheLimitIsRefusedAndAFreedSlotCanBeReused() {
        List<Subscriber> subscribers = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            subscribers.add(store.subscribe(null, new RecordingSubscriber()));
        }
        assertThat(store.subscriberCount()).isEqualTo(32);
        assertThatThrownBy(() -> store.subscribe(null, new RecordingSubscriber()))
            .isInstanceOfSatisfying(CommandRejectedException.class,
                e -> assertThat(e.problem().type()).isEqualTo(ProblemType.SUBSCRIBER_LIMIT));
        subscribers.get(0).close();
        assertThat(store.subscriberCount()).isEqualTo(31);
        subscribers.add(store.subscribe(null, new RecordingSubscriber()));
        assertThat(store.subscriberCount()).isEqualTo(32);
        subscribers.forEach(Subscriber::close);
        assertThat(store.subscriberCount()).isZero();
    }

    @Test
    void aRandomEpochIsGeneratedWhenNoneIsGiven() {
        StateStore first = new StateStore(TestData.HUE, scheduler.clock(), scheduler);
        StateStore second = new StateStore(TestData.HUE, scheduler.clock(), scheduler);
        assertThat(first.epoch()).isNotEqualTo(second.epoch()).hasSize(36);
        assertThat(store.epoch()).isEqualTo(TestData.EPOCH.toString());
    }

    @Test
    void needsItsCollaborators() {
        assertThatNullPointerException()
            .isThrownBy(() -> new StateStore(null, scheduler.clock(), scheduler, TestData.EPOCH))
            .withMessage("service");
        assertThatNullPointerException()
            .isThrownBy(() -> new StateStore(TestData.HUE, null, scheduler, TestData.EPOCH)).withMessage("clock");
        assertThatNullPointerException()
            .isThrownBy(() -> new StateStore(TestData.HUE, scheduler.clock(), null, TestData.EPOCH))
            .withMessage("scheduler");
        assertThatNullPointerException()
            .isThrownBy(() -> new StateStore(TestData.HUE, scheduler.clock(), scheduler, null))
            .withMessage("epoch");
        assertThatNullPointerException().isThrownBy(() -> store.subscribe(null, null)).withMessage("sink");
    }

    @Test
    void seqOrderIsDeliveryOrderUnderConcurrentUpdates() throws Exception {
        int threads = 8;
        int updatesEach = 25;
        RecordingSubscriber sink = new RecordingSubscriber();
        store.subscribe(null, sink);
        runConcurrently(threads, thread -> {
            for (int i = 0; i < updatesEach; i++) {
                int value = i;
                store.update(TestData.room("t" + thread + "r" + i), state -> state.withReported(value));
            }
        });
        int total = threads * updatesEach;
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.events()).hasSize(total + 1));
        assertThat(sink.events()).extracting(Event::seq)
            .containsExactlyElementsOf(java.util.stream.LongStream.rangeClosed(0, total).boxed().toList());
        assertThat(sink.events().get(0).type()).isEqualTo(EventType.SNAPSHOT);
    }

    @Test
    void noChangeFallsBetweenTheSnapshotAndTheStreamWhenSubscribingDuringUpdates() throws Exception {
        int updaters = 3;
        int updates = 300;
        List<RecordingSubscriber> sinks = new ArrayList<>();
        runConcurrently(updaters + 1, thread -> {
            if (thread == updaters) {
                for (int s = 0; s < 6; s++) {
                    RecordingSubscriber sink = new RecordingSubscriber();
                    synchronized (sinks) {
                        sinks.add(sink);
                    }
                    store.subscribe(null, sink);
                }
                return;
            }
            for (int i = 1; i <= updates; i++) {
                int value = i;
                store.update(TestData.room("u" + thread), state -> state.withReported(value));
            }
        });
        for (RecordingSubscriber sink : sinks) {
            await().atMost(PATIENCE).untilAsserted(() -> assertThat(viewOf(sink)).isEqualTo(finalView(updaters,
                updates)));
            assertSeqIncreasing(sink.events());
        }
    }

    private static Map<String, Object> finalView(int updaters, int updates) {
        Map<String, Object> view = new HashMap<>();
        for (int u = 0; u < updaters; u++) {
            view.put("rooms/u" + u, updates);
        }
        return view;
    }

    /** Applies the stream to its snapshot, the way a client would. */
    private static Map<String, Object> viewOf(RecordingSubscriber sink) {
        Map<String, Object> view = new HashMap<>();
        for (Event event : sink.events()) {
            if (event.type() == EventType.SNAPSHOT) {
                ((SnapshotData) event.data()).resources().forEach((path, state) -> view.put(path, state.reported()));
            } else {
                view.put(event.resource(), ((ResourceState) event.data()).reported());
            }
        }
        return view;
    }

    private static void assertSeqIncreasing(List<Event> events) {
        assertThat(events.get(0).type()).isEqualTo(EventType.SNAPSHOT);
        long previous = events.get(0).seq();
        for (Event event : events.subList(1, events.size())) {
            assertThat(event.seq()).isGreaterThan(previous);
            previous = event.seq();
        }
    }

    private interface Body {
        void run(int thread) throws Exception;
    }

    private static void runConcurrently(int threads, Body body) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int thread = t;
                futures.add(pool.submit(() -> {
                    go.await();
                    body.run(thread);
                    return null;
                }));
            }
            go.countDown();
            for (Future<?> future : futures) {
                future.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }
    /** A heartbeat that kept the lock would stop every change and every read from any other thread. */
    @Test
    void aHeartbeatLeavesTheStoreFreeForOtherThreads() throws Exception {
        store.subscribe(null, new RecordingSubscriber());
        scheduler.advance(Duration.ofSeconds(15));

        Thread updating = Thread.ofPlatform().daemon().start(
            () -> store.update(lounge, before -> before.withReported("on")));

        assertThat(updating.join(PATIENCE)).isTrue();
    }

    @Test
    void aHeartbeatThatFailsLeavesTheStoreFreeToo() throws Exception {
        AtomicBoolean stopped = new AtomicBoolean();
        Clock failing = new Clock() {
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
                if (stopped.get()) {
                    throw new IllegalStateException("no time");
                }
                return scheduler.clock().instant();
            }
        };
        StateStore own = new StateStore(TestData.HUE, failing, scheduler, TestData.EPOCH);
        own.subscribe(null, new RecordingSubscriber());
        stopped.set(true);
        try {
            scheduler.advance(Duration.ofSeconds(15));
        } catch (IllegalStateException e) {
            assertThat(e).hasMessage("no time");
        }
        stopped.set(false);

        Thread updating = Thread.ofPlatform().daemon().start(
            () -> own.update(lounge, before -> before.withReported("on")));

        assertThat(updating.join(PATIENCE)).isTrue();
    }
}
