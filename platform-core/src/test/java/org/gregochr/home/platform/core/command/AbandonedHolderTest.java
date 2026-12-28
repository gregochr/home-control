package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;
import static org.gregochr.home.platform.core.testing.TestPatience.SOCKET_SECONDS;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Instant;
import java.time.Duration;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.state.SubscriberSink;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.gregochr.home.platform.core.testing.PolledTicker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A thread that holds a queue's lock stalls in a spec hook, shutdown gives up on the lock and settles the queue's
 * commands without it, and then the hook returns. Whatever the holder does next must not accept a command that has
 * no outcome, run a command that was already settled, overwrite a real result, or write a stale pending id back.
 */
class AbandonedHolderTest {

    /**
     * A hang guard, not a latency assertion and not TestPatience: it only turns a hang into a failure, it is
     * far above what these tests need, and PIT must not shorten it, or a slow mutant would fail on the guard
     * and not on the assertion that should kill it.
     */
    private static final Duration BUDGET = Duration.ofSeconds(10);
    private static final int FLUSH_EVERY = 50;

    /** Shutdown reads this ticker, which moves 100 ms on every read, so giving up on a stuck lock takes ten reads. */
    private final QueueHarness h = new QueueHarness(QueueConfig.DEFAULT, new PolledTicker(Duration.ofMillis(100)),
        "lounge", "kitchen");
    private final AtomicBoolean armed = new AtomicBoolean();
    private final CountDownLatch parked = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final AtomicInteger executed = new AtomicInteger();
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void releaseTheParkedHook() {
        release.countDown();
        threads.shutdown();
    }

    /** A spec whose {@code desired} hook, once armed, parks the thread that calls it (always under the lock). */
    private FakeCommandSpec blocker() {
        return FakeCommandSpec.named("blocker").family(TestSpecs.GROUPING).desired(before -> {
            if (armed.get()) {
                parked.countDown();
                try {
                    release.await(SOCKET_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return "grouped";
        }).build();
    }

    private void awaitParked() throws InterruptedException {
        assertThat(parked.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).as("the hook is parked").isTrue();
    }

    /** Shutdown gives up on the stuck lock and settles without it; then the parked hook is let go. */
    private void shutdownThenResume(CompletableFuture<?> holder) throws Exception {
        assertTimeoutPreemptively(BUDGET, () -> h.queues.shutdown(Duration.ZERO));
        release.countDown();
        holder.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);
    }

    /**
     * Waits until the subscriber's sender has delivered the command event of {@code id}. The sender is FIFO, so
     * everything before it has been delivered too. The flood of filler commands calls this every
     * {@link #FLUSH_EVERY}, so the subscriber's queue (256 entries) cannot overflow and close the subscriber
     * however long the sender thread is starved of CPU.
     */
    private static void awaitDelivered(List<Event> events, CommandId id) {
        String wanted = id.value().toString();
        await().atMost(PATIENCE).until(() -> events.stream().anyMatch(event -> event.type() == EventType.COMMAND
            && ((CommandEventData) event.data()).commandId().equals(wanted)));
    }

    private void assertDropped(CommandId id) {
        CommandStatus status = h.queues.status(id).orElseThrow();
        assertThat(status.phase()).isEqualTo(CommandStatus.Phase.FINAL);
        assertThat(status.outcome()).isInstanceOf(Outcome.DroppedStale.class);
    }

    @Test
    void anEnqueueThatResumesAfterTheFallbackIsNotLeftAcceptedWithoutAnOutcome() throws Exception {
        armed.set(true);
        CompletableFuture<CommandId> holder =
            CompletableFuture.supplyAsync(() -> h.enqueue("lounge", blocker()), threads);
        awaitParked();

        shutdownThenResume(holder);

        assertDropped(holder.get());
        ResourceQueue queue = h.queues.queueFor(QueueHarness.room("lounge")).orElseThrow();
        assertThat(queue.headWaitingSince()).as("nothing stays queued").isEmpty();
        assertThat(h.state("lounge").pendingCommandId()).isNull();
    }

    @Test
    void aFreezeThatResumesAfterTheFallbackDoesNotRunTheSettledCommand() throws Exception {
        h.behaviour = (command, context) -> {
            executed.incrementAndGet();
            return new Outcome.Succeeded(false, null);
        };
        CommandId id = h.enqueue("lounge", blocker());
        armed.set(true);
        CompletableFuture<Boolean> holder = CompletableFuture.supplyAsync(() -> h.runNext("lounge"), threads);
        awaitParked();

        shutdownThenResume(holder);

        assertThat(executed.get()).as("the executor never ran").isZero();
        assertDropped(id);
        assertThat(h.state("lounge").pendingCommandId()).isNull();
    }

    @Test
    void aFinishThatResumesAfterTheFallbackKeepsTheRealResultAndDropsWhatIsQueued() throws Exception {
        h.behaviour = (command, context) -> {
            armed.set(true);
            return new Outcome.Succeeded(false, null);
        };
        CommandId first = h.enqueue("lounge", TestSpecs.on());
        CommandId second = h.enqueue("lounge", blocker());
        CompletableFuture<Boolean> holder = CompletableFuture.supplyAsync(() -> h.runNext("lounge"), threads);
        awaitParked();

        shutdownThenResume(holder);

        assertThat(h.outcome(first)).as("the real result is not overwritten").isInstanceOf(Outcome.Succeeded.class);
        assertDropped(second);
    }

    @Test
    void aReportThatResumesAfterTheFallbackDoesNotWriteTheStalePendingIdBack() throws Exception {
        CommandId id = h.enqueue("lounge", blocker());
        armed.set(true);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> h.report("lounge", Map.of()), threads);
        awaitParked();

        shutdownThenResume(holder);

        assertDropped(id);
        assertThat(h.state("lounge").pendingCommandId()).isNull();
        assertThat(h.desired("lounge", TestSpecs.GROUPING)).isNull();
    }

    @Test
    void aFinishThatResumesAfterItsOutcomeWasEvictedStillSettlesOnceAndKeepsTheSuccess() throws Exception {
        List<Event> events = new CopyOnWriteArrayList<>();
        h.store.subscribe(null, new SubscriberSink() {
            @Override
            public void send(Event event) throws IOException {
                events.add(event);
            }

            @Override
            public void sendHeartbeat(Instant at) {
                // not needed
            }

            @Override
            public void close() {
                // not needed
            }
        });
        h.behaviour = (command, context) -> {
            armed.set(command.resource().equals(QueueHarness.room("lounge")));
            return new Outcome.Succeeded(false, null);
        };
        CommandId first = h.enqueue("lounge", TestSpecs.on());
        h.enqueue("lounge", blocker());
        CompletableFuture<Boolean> holder = CompletableFuture.supplyAsync(() -> h.runNext("lounge"), threads);
        awaitParked();
        armed.set(false);
        for (int i = 0; i <= OutcomeStore.CAPACITY; i++) {
            CommandId filler = h.enqueue("kitchen", TestSpecs.on());
            h.runNext("kitchen");
            if (i % FLUSH_EVERY == 0) {
                awaitDelivered(events, filler);
            }
        }
        assertThat(h.queues.outcomes().find(first)).as("the success was evicted from the history").isEmpty();

        shutdownThenResume(holder);
        h.store.update(QueueHarness.room("lounge"), state -> state.withReported("sentinel"));

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(events).anyMatch(event ->
            event.type() == EventType.STATE && "sentinel".equals(((ResourceState) event.data()).reported())));
        List<CommandEventStatus> ofFirst = events.stream().filter(event -> event.type() == EventType.COMMAND)
            .map(event -> (CommandEventData) event.data())
            .filter(data -> data.commandId().equals(first.value().toString()))
            .map(CommandEventData::status).toList();
        assertThat(ofFirst).as("one command event, and it is the success")
            .containsExactly(CommandEventStatus.SUCCEEDED);
    }

    @Test
    void aHolderThatPublishesAfterTheSwapCannotMakeTheAbandonedQueueLookLive() throws Exception {
        armed.set(true);
        CompletableFuture<CommandId> holder =
            CompletableFuture.supplyAsync(() -> h.enqueue("lounge", blocker()), threads);
        awaitParked();
        ResourceQueue queue = h.queues.queueFor(QueueHarness.room("lounge")).orElseThrow();

        shutdownThenResume(holder);

        CommandId id = holder.get();
        assertThat(queue.live(id)).as("the sentinel was not overwritten by the resumed holder").isEmpty();
        assertThat(queue.sequenceOf(id)).isEmpty();
        assertDropped(id);
    }

    @Test
    void aHolderThatPublishedBeforeTheSwapIsInTheSnapshotTheFallbackSettles() throws Exception {
        CommandId id = h.enqueue("lounge", TestSpecs.on());
        ResourceQueue queue = h.queues.queueFor(QueueHarness.room("lounge")).orElseThrow();
        assertThat(queue.live(id)).as("published before the swap").isPresent();

        queue.settleWithoutLock();

        assertDropped(id);
        assertThat(queue.live(id)).isEmpty();
        assertThat(h.state("lounge").pendingCommandId()).isNull();
    }
}
