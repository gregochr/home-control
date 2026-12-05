package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.Test;

/**
 * Concurrent enqueues, reports and settle timeouts on one resource, with a real worker. A lock-order mistake between
 * the queue lock and the state-store lock shows up as a deadlock, which the timeout turns into a failure.
 */
class LockOrderStressTest {

    private static final Duration LIMIT = Duration.ofSeconds(60);
    private static final int ROUNDS = 3000;

    private final QueueHarness h = new QueueHarness("lounge", "kitchen", "home");
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    /** The all-off stand-in: it says when it is running, then stays running until the test releases it. */
    private record AllOff(CountDownLatch started, CountDownLatch release) {
    }

    private static FakeCommandSpec allOff(AllOff allOff) {
        return FakeCommandSpec.named("all-off").payload(allOff).build();
    }

    @Test
    void enqueueReportAndSettleTimeoutsTogetherNeitherDeadlockNorLoseCommands() {
        h.behaviour = (command, context) -> {
            if (command.spec() instanceof FakeCommandSpec spec && spec.payload() instanceof AllOff allOff) {
                allOff.started().countDown();
                allOff.release().await();
            }
            return new Outcome.Succeeded(false, null);
        };
        h.queues.start();
        AtomicReference<CommandId> last = new AtomicReference<>();

        CompletableFuture<Void> enqueuer = CompletableFuture.runAsync(() -> {
            for (int i = 0; i < ROUNDS; i++) {
                try {
                    last.set(h.enqueue("lounge", i % 3 == 0 ? TestSpecs.off() : i % 3 == 1 ? TestSpecs.on()
                        : TestSpecs.toggle()));
                } catch (CommandRejectedException full) {
                    assertThat(full.problem().status()).isEqualTo(429);
                }
            }
        }, threads);
        CompletableFuture<Void> reporter = CompletableFuture.runAsync(() -> {
            for (int i = 0; i < ROUNDS; i++) {
                h.report("lounge", Map.of("lighting", i % 2 == 0 ? "on" : "off"));
            }
        }, threads);
        CompletableFuture<Void> timeouts = CompletableFuture.runAsync(() -> {
            for (int i = 0; i < ROUNDS; i++) {
                h.scheduler.advance(Duration.ofSeconds(1));
                h.queues.clearSettling(QueueHarness.room("lounge"));
            }
        }, threads);

        AtomicInteger sweeps = new AtomicInteger();
        CompletableFuture<Void> sweeper = CompletableFuture.runAsync(() -> sweepAcrossQueues(sweeps), threads);

        CompletableFuture.allOf(enqueuer, reporter, timeouts, sweeper).orTimeout(LIMIT.toSeconds(),
            TimeUnit.SECONDS).join();

        await().atMost(LIMIT).untilAsserted(() -> {
            ResourceState state = h.state("lounge");
            assertThat(state.pendingCommandId()).isNull();
            assertThat(h.state("kitchen").pendingCommandId()).isNull();
            assertThat(h.queues.status(last.get()).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.FINAL);
        });
        assertThat(sweeps.get()).isEqualTo(ROUNDS / 3);
        assertThat(h.scheduler.failures()).isEmpty();
        threads.shutdown();
        h.queues.shutdown(Duration.ofSeconds(2));
    }

    /**
     * Sweeps two rooms on behalf of a command on a third queue, one round at a time: the stand-in is enqueued, the
     * sweeper waits until it is running (as the real all-off sweeps from inside its executor, so it is live and the
     * harness clock racing past the outcome store's TTL cannot expire it), sweeps both rooms, releases it and waits
     * for it to finish. At most one is in flight, so {@code home}'s queue never fills and every round sweeps. The
     * rooms are enqueued to, reported to and run meanwhile: one queue lock at a time, so no lock order to get wrong.
     */
    private void sweepAcrossQueues(AtomicInteger sweeps) {
        CommandFamily lighting = CommandFamily.of(TestSpecs.LIGHTING);
        for (int i = 0; i < ROUNDS / 3; i++) {
            AllOff allOff = new AllOff(new CountDownLatch(1), new CountDownLatch(1));
            CommandId into = h.enqueue("home", allOff(allOff));
            try {
                assertThat(awaitStarted(allOff)).as("the stand-in started running").isTrue();
                h.queues.supersedeQueued(QueueHarness.room("lounge"), lighting, into);
                h.queues.supersedeQueued(QueueHarness.room("kitchen"), lighting, into);
                sweeps.incrementAndGet();
            } finally {
                allOff.release().countDown();
            }
            await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(1)).atMost(LIMIT)
                .until(() -> finished(into));
        }
    }

    /** Final, or already expired from the outcome store (the racing clock can age it out at once): never live. */
    private boolean finished(CommandId id) {
        return h.queues.status(id).map(status -> status.phase() == CommandStatus.Phase.FINAL).orElse(true);
    }

    private static boolean awaitStarted(AllOff allOff) {
        try {
            return allOff.started().await(LIMIT.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the stand-in to start", e);
        }
    }
}
