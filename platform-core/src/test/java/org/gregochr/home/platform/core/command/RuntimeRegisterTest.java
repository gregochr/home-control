package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

import org.gregochr.home.platform.core.liveness.LivenessReport;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.testing.PolledTicker;
import org.gregochr.home.platform.core.testing.RecordingSubscriber;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Discovery adds rooms, zones and scenes after the queues have started. */
class RuntimeRegisterTest {

    private static final Duration PATIENCE = Duration.ofSeconds(20);

    private final PolledTicker ticker = new PolledTicker();
    private final QueueHarness h = new QueueHarness(QueueConfig.DEFAULT, ticker, "lounge");
    private final AtomicBoolean release = new AtomicBoolean();
    private final CountDownLatch started = new CountDownLatch(1);
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void cleanUp() {
        ShutdownRun.closeAll();
        release.set(true);
        threads.shutdown();
        h.queues.shutdown(Duration.ofSeconds(1));
    }

    private ResourceQueue queue(String room) {
        return h.queues.queueFor(QueueHarness.room(room)).orElseThrow();
    }

    /** An executor that ignores interruption until the test releases it. */
    private Outcome.Executed stuck(QueuedCommand command, ExecutionContext context) {
        started.countDown();
        while (!release.get()) {
            Thread.interrupted();
            LockSupport.parkNanos(Duration.ofMillis(5).toNanos());
        }
        return new Outcome.Succeeded(false, null);
    }

    @Test
    void aQueueRegisteredAfterStartRunsItsCommandOnItsOwnWorker() {
        h.queues.start();

        h.queues.register(QueueHarness.room("kitchen"));

        assertThat(queue("kitchen").workerThread().isAlive()).isTrue();
        assertThat(h.state("kitchen")).isEqualTo(ResourceState.EMPTY);
        CommandId id = h.enqueue("kitchen", TestSpecs.on());
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(h.queues.status(id).orElseThrow().phase())
            .isEqualTo(CommandStatus.Phase.FINAL));
        assertThat(h.outcome(id)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(h.seen).extracting(QueueHarness.Seen::command).containsExactly("on");
    }

    @Test
    void aQueueRegisteredBeforeStartHasNoWorkerUntilStart() {
        assertThat(queue("lounge").workerThread()).isNull();

        h.queues.start();

        assertThat(queue("lounge").workerThread().isAlive()).isTrue();
    }

    @Test
    void aResourceRegisteredAfterASubscriberSubscribedIsAnnouncedWithAnEmptyStateEvent() {
        RecordingSubscriber sink = new RecordingSubscriber();
        h.store.subscribe(null, sink);
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(sink.events()).hasSize(1));

        h.queues.register(QueueHarness.room("kitchen"));

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(sink.events()).hasSize(2));
        Event announced = sink.events().get(1);
        assertThat(announced.type()).isEqualTo(EventType.STATE);
        assertThat(announced.resource()).isEqualTo("rooms/kitchen");
        assertThat(announced.data()).isEqualTo(ResourceState.EMPTY);
        assertThat(h.store.snapshot()).containsKey("rooms/kitchen");
    }

    @Test
    void theLateQueueAppearsInTheLivenessReport() {
        h.queues.start();

        h.queues.register(QueueHarness.room("kitchen"));

        LivenessReport report = h.liveness.evaluate();
        assertThat(report.checks()).containsOnlyKeys("queue hue:rooms/lounge worker",
            "queue hue:rooms/lounge running", "queue hue:rooms/lounge head", "queue hue:rooms/lounge lock",
            "queue hue:rooms/kitchen worker",
            "queue hue:rooms/kitchen running", "queue hue:rooms/kitchen head", "queue hue:rooms/kitchen lock");
        assertThat(report.healthy()).isTrue();
    }

    @Test
    void registeringTheSameResourceTwiceStillThrowsAfterStart() {
        h.queues.start();
        h.queues.register(QueueHarness.room("kitchen"));

        assertThatIllegalStateException().isThrownBy(() -> h.queues.register(QueueHarness.room("kitchen")))
            .withMessageContaining("already registered");
        assertThatIllegalStateException().isThrownBy(() -> h.queues.register(QueueHarness.room("lounge")))
            .withMessageContaining("already registered");
    }

    @Test
    void registeringAfterShutdownThrows() {
        h.queues.start();
        h.queues.shutdown(Duration.ofSeconds(1));

        assertThatIllegalStateException().isThrownBy(() -> h.queues.register(QueueHarness.room("kitchen")))
            .withMessageContaining("shutdown");
        assertThat(h.queues.queueFor(QueueHarness.room("kitchen"))).isEmpty();
    }

    @Test
    void registeringWhileShutdownIsDrainingThrows() {
        CountDownLatch hold = new CountDownLatch(1);
        h.behaviour = (command, context) -> {
            started.countDown();
            hold.await();
            return new Outcome.Succeeded(false, null);
        };
        h.enqueue("lounge", TestSpecs.on());
        h.queues.start();
        await().atMost(PATIENCE).until(() -> started.getCount() == 0);

        CompletableFuture<Void> shutdown = CompletableFuture.runAsync(() -> h.queues.shutdown(Duration.ofSeconds(30)),
            threads);
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(refused()).isEqualTo(ProblemType.SHUTTING_DOWN));

        assertThatIllegalStateException().isThrownBy(() -> h.queues.register(QueueHarness.room("kitchen")))
            .withMessageContaining("shutdown");
        hold.countDown();
        shutdown.orTimeout(30, TimeUnit.SECONDS).join();
        assertThat(h.queues.queueFor(QueueHarness.room("kitchen"))).isEmpty();
    }

    private ProblemType refused() {
        try {
            h.enqueue("lounge", TestSpecs.off());
            return null;
        } catch (CommandRejectedException e) {
            return e.problem().type();
        }
    }

    @Test
    void shutdownDrainsALateQueueWithinTheDrainBudget() {
        h.queues.start();
        h.queues.register(QueueHarness.room("kitchen"));
        CommandId first = h.enqueue("kitchen", TestSpecs.favourite());
        CommandId second = h.enqueue("kitchen", TestSpecs.on());

        h.queues.shutdown(Duration.ofSeconds(10));

        assertThat(h.outcome(first)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(h.outcome(second)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(h.queues.abandonedWorkers()).isEmpty();
    }

    @Test
    void shutdownJoinsAStuckLateQueueWithinTheSameTwoSecondBudget() throws InterruptedException {
        h.behaviour = this::stuck;
        h.queues.start();
        h.queues.register(QueueHarness.room("kitchen"));
        CommandId id = h.enqueue("kitchen", TestSpecs.on());
        assertThat(started.await(20, TimeUnit.SECONDS)).isTrue();

        ShutdownRun run = new ShutdownRun(h.queues, Duration.ofMillis(200), ticker);
        run.advanceAndExpectRunning(Duration.ofMillis(200));
        run.advanceAndExpectRunning(CommandQueues.JOIN_BUDGET.minusNanos(1));
        run.advanceAndExpectDone(Duration.ofNanos(1));
        assertThat(h.outcome(id)).isEqualTo(new Outcome.Abandoned());
        assertThat(h.queues.abandonedWorkers()).containsExactly(QueueHarness.room("kitchen"));
    }

    @Test
    void anEnqueueRacingTheRegisterIsEitherUnknownOrRunsOnTheNewWorker() {
        h.queues.start();
        CompletableFuture<Void> registrar = CompletableFuture.runAsync(
            () -> h.queues.register(QueueHarness.room("late")), threads);
        CompletableFuture<CommandId> enqueuer = CompletableFuture.supplyAsync(() -> {
            while (true) {
                try {
                    return h.enqueue("late", TestSpecs.on());
                } catch (CommandRejectedException rejected) {
                    if (rejected.problem().type() != ProblemType.UNKNOWN_RESOURCE) {
                        throw rejected;
                    }
                }
            }
        }, threads);

        CommandId id = enqueuer.orTimeout(30, TimeUnit.SECONDS).join();
        registrar.orTimeout(30, TimeUnit.SECONDS).join();

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(h.queues.status(id).orElseThrow().phase())
            .isEqualTo(CommandStatus.Phase.FINAL));
        assertThat(h.outcome(id)).isEqualTo(new Outcome.Succeeded(false, null));
    }

    @Test
    void manyThreadsRegisteringAndEnqueuingTogetherLoseNothing() {
        h.queues.start();
        int rooms = 16;
        List<CompletableFuture<List<CommandId>>> futures = new ArrayList<>();
        for (int i = 0; i < rooms; i++) {
            String key = "r" + i;
            futures.add(CompletableFuture.supplyAsync(() -> {
                h.queues.register(QueueHarness.room(key));
                List<CommandId> ids = new ArrayList<>();
                for (int j = 0; j < 5; j++) {
                    ids.add(h.enqueue(key, TestSpecs.plain("c" + j)));
                }
                return ids;
            }, threads));
        }

        List<CommandId> all = new ArrayList<>();
        for (CompletableFuture<List<CommandId>> future : futures) {
            all.addAll(future.orTimeout(30, TimeUnit.SECONDS).join());
        }

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(all).allSatisfy(id ->
            assertThat(h.queues.status(id).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.FINAL)));
        assertThat(all).hasSize(rooms * 5);
        assertThat(h.seen).hasSize(rooms * 5);
        assertThat(all).allSatisfy(id -> assertThat(h.outcome(id)).isEqualTo(new Outcome.Succeeded(false, null)));
    }
}
