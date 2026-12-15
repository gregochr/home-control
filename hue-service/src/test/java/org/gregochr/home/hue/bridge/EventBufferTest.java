package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.AdvancingWaiter;
import org.gregochr.home.platform.core.testing.BlockingWaiter;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The bounded hand-over between the HTTP thread and the loop. */
class EventBufferTest {

    private final ManualClock clock = new ManualClock();
    private final ParkingWaiter parking = new ParkingWaiter(clock);
    private final java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors
        .newVirtualThreadPerTaskExecutor();

    @AfterEach
    void stop() {
        executor.shutdownNow();
    }

    private static CacheEvent event(String id) {
        return new CacheEvent(CacheEvent.Kind.UPDATE, BridgeJson.mapper().readTree("{\"id\":\"" + id + "\"}"));
    }

    private static List<String> ids(EventBuffer.Drained drained) {
        return drained.events().stream().map(event -> event.data().path("id").asString()).toList();
    }

    private EventBuffer buffer(int capacity) {
        return new EventBuffer(capacity, new AdvancingWaiter(clock));
    }

    @Test
    void aBatchThatFitsIsKeptInOrder() {
        EventBuffer buffer = buffer(3);

        assertThat(buffer.offer(List.of(event("a"), event("b")))).isTrue();
        assertThat(buffer.offer(List.of(event("c")))).isTrue();

        EventBuffer.Drained drained = buffer.drain();
        assertThat(ids(drained)).containsExactly("a", "b", "c");
        assertThat(drained.overflowed()).isFalse();
        assertThat(buffer.overflowed()).isFalse();
    }

    @Test
    void aBatchOneOverTheCapacityOverflowsAndLosesTheBuffer() {
        EventBuffer buffer = buffer(3);
        buffer.offer(List.of(event("a"), event("b")));

        assertThat(buffer.offer(List.of(event("c"), event("d")))).isFalse();

        assertThat(buffer.overflowed()).isTrue();
        EventBuffer.Drained drained = buffer.drain();
        assertThat(drained.overflowed()).isTrue();
        assertThat(drained.events()).isEmpty();
    }

    @Test
    void onceOverflowedNothingMoreIsKept() {
        EventBuffer buffer = buffer(1);
        buffer.offer(List.of(event("a"), event("b")));

        assertThat(buffer.offer(List.of(event("c")))).isFalse();

        assertThat(buffer.drain().events()).isEmpty();
    }

    @Test
    void drainingEmptiesTheBufferSoItCanTakeMore() {
        EventBuffer buffer = buffer(2);
        buffer.offer(List.of(event("a"), event("b")));
        buffer.drain();

        assertThat(buffer.offer(List.of(event("c"), event("d")))).isTrue();

        assertThat(ids(buffer.drain())).containsExactly("c", "d");
    }

    @Test
    void aStreamThatEndedCleanlyHasNoCause() {
        EventBuffer buffer = buffer(3);

        buffer.end(null);

        EventBuffer.Drained drained = buffer.drain();
        assertThat(drained.ended()).isTrue();
        assertThat(drained.cause()).isNull();
    }

    @Test
    void aStreamThatFailedKeepsItsFirstCause() {
        EventBuffer buffer = buffer(3);
        IOException first = new IOException("first");

        buffer.end(first);
        buffer.end(new IOException("second"));

        assertThat(buffer.drain().cause()).isSameAs(first);
    }

    @Test
    void anEndIsStillThereAfterADrain() {
        EventBuffer buffer = buffer(3);
        buffer.end(null);
        buffer.drain();

        assertThat(buffer.drain().ended()).isTrue();
    }

    @Test
    void waitingForChangeReturnsAtOnceWhenThereAreEvents() throws Exception {
        EventBuffer buffer = buffer(3);
        buffer.offer(List.of(event("a")));
        Instant before = clock.instant();

        buffer.awaitChange(Deadline.after(clock.ticker(), Duration.ofSeconds(10)));

        assertThat(clock.instant()).isEqualTo(before);
    }

    @Test
    void waitingForChangeReturnsAtOnceWhenTheStreamEnded() throws Exception {
        EventBuffer buffer = buffer(3);
        buffer.end(null);
        Instant before = clock.instant();

        buffer.awaitChange(Deadline.after(clock.ticker(), Duration.ofSeconds(10)));

        assertThat(clock.instant()).isEqualTo(before);
    }

    @Test
    void waitingForChangeReturnsAtOnceWhenTheBufferOverflowed() throws Exception {
        EventBuffer buffer = buffer(1);
        buffer.offer(List.of(event("a"), event("b")));
        Instant before = clock.instant();

        buffer.awaitChange(Deadline.after(clock.ticker(), Duration.ofSeconds(10)));

        assertThat(clock.instant()).isEqualTo(before);
    }

    @Test
    void waitingForChangeReturnsAtOnceAfterAWakeUpAndADrainClearsIt() throws Exception {
        EventBuffer buffer = buffer(3);
        buffer.wake();
        Instant before = clock.instant();

        buffer.awaitChange(Deadline.after(clock.ticker(), Duration.ofSeconds(10)));
        assertThat(clock.instant()).as("woken: no wait").isEqualTo(before);

        buffer.drain();
        buffer.awaitChange(Deadline.after(clock.ticker(), Duration.ofSeconds(10)));
        assertThat(clock.instant()).as("the drain cleared it: it waits to the deadline")
            .isEqualTo(before.plusSeconds(10));
    }

    @Test
    void waitingForChangeEndsWhenTheDeadlinePassesWithNothingToTake() throws Exception {
        EventBuffer buffer = buffer(3);
        Instant before = clock.instant();

        buffer.awaitChange(Deadline.after(clock.ticker(), Duration.ofSeconds(10)));

        assertThat(clock.instant()).isEqualTo(before.plusSeconds(10));
    }

    @Test
    void aWaiterIsWokenByAnEventOfAnotherThread() throws Exception {
        EventBuffer buffer = new EventBuffer(3, parking);
        Future<?> waiting = executor.submit(() -> {
            buffer.awaitChange(Deadline.after(clock.ticker(), Duration.ofSeconds(10)));
            return null;
        });
        parking.awaitParked(1);

        buffer.offer(List.of(event("a")));

        waiting.get(TestPatience.SECONDS, TimeUnit.SECONDS);
        assertThat(ids(buffer.drain())).containsExactly("a");
    }

    @Test
    void aWaiterIsWokenByAWakeUpOfAnotherThread() throws Exception {
        EventBuffer buffer = new EventBuffer(3, parking);
        Deadline until = Deadline.after(clock.ticker(), Duration.ofSeconds(10));
        Future<?> waiting = executor.submit(() -> {
            buffer.awaitChange(until);
            return null;
        });
        parking.awaitParked(1);
        assertThat(waiting).as("the waiter is parked until something changes").isNotDone();

        buffer.wake();

        waiting.get(TestPatience.SECONDS, TimeUnit.SECONDS);
        assertThat(waiting.state()).isEqualTo(Future.State.SUCCESS);
        assertThat(until.hasPassed()).as("it was woken, not timed out").isFalse();
        assertThat(buffer.drain().events()).as("nothing was buffered").isEmpty();
    }

    @Test
    void aWaiterIsWokenByTheStreamEndingOnAnotherThread() throws Exception {
        BlockingWaiter blocking = new BlockingWaiter();
        EventBuffer buffer = new EventBuffer(3, blocking);
        Deadline until = Deadline.after(clock.ticker(), Duration.ofSeconds(10));
        Future<?> waiting = executor.submit(() -> {
            buffer.awaitChange(until);
            return null;
        });
        blocking.awaitWaits(1);

        buffer.end(null);

        waiting.get(TestPatience.SECONDS, TimeUnit.SECONDS);
        assertThat(waiting.state()).isEqualTo(Future.State.SUCCESS);
        assertThat(buffer.drain().ended()).isTrue();
    }

    @Test
    void awaitSizeSeesEventsThatArriveFromAnotherThread() throws Exception {
        EventBuffer buffer = buffer(3);
        Future<Boolean> sizeSeen = executor.submit(() -> buffer.awaitSize(2, TestPatience.PATIENCE));

        buffer.offer(List.of(event("a")));
        buffer.offer(List.of(event("b")));

        assertThat(sizeSeen.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void awaitSizeGivesUpAfterItsPatience() throws Exception {
        EventBuffer buffer = buffer(3);

        assertThat(buffer.awaitSize(1, Duration.ofMillis(20))).isFalse();
    }

    @Test
    void awaitSizeIsTrueAtOnceWhenEnoughIsBuffered() throws Exception {
        EventBuffer buffer = buffer(3);
        buffer.offer(List.of(event("a")));

        assertThat(buffer.awaitSize(1, Duration.ZERO)).isTrue();
    }

    @Test
    void awaitEndedGivesUpAfterItsPatience() throws Exception {
        EventBuffer buffer = buffer(3);

        assertThat(buffer.awaitEnded(Duration.ofMillis(20))).isFalse();
        assertThat(buffer.awaitEnded(Duration.ZERO)).isFalse();
    }

    @Test
    void awaitEndedIsTrueAtOnceWhenTheStreamHasEnded() throws Exception {
        EventBuffer buffer = buffer(3);
        buffer.end(null);

        assertThat(buffer.awaitEnded(Duration.ZERO)).isTrue();
    }

    @Test
    void awaitEndedSeesAnEndThatArrivesFromAnotherThread() throws Exception {
        EventBuffer buffer = buffer(3);
        Future<Boolean> ended = executor.submit(() -> buffer.awaitEnded(TestPatience.PATIENCE));

        buffer.end(null);

        assertThat(ended.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
    }
}
