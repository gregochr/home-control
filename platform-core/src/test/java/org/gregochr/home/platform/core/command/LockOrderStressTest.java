package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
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

    /** The all-off stand-in holds its own latch, so it stays live (running or queued) until its sweeps are done. */
    private static FakeCommandSpec allOff(CountDownLatch sweepsDone) {
        return FakeCommandSpec.named("all-off").payload(sweepsDone).build();
    }

    @Test
    void enqueueReportAndSettleTimeoutsTogetherNeitherDeadlockNorLoseCommands() {
        h.behaviour = (command, context) -> {
            if (command.spec() instanceof FakeCommandSpec spec && spec.payload() instanceof CountDownLatch latch) {
                latch.await();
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
        });
        CompletableFuture<Void> reporter = CompletableFuture.runAsync(() -> {
            for (int i = 0; i < ROUNDS; i++) {
                h.report("lounge", Map.of("lighting", i % 2 == 0 ? "on" : "off"));
            }
        });
        CompletableFuture<Void> timeouts = CompletableFuture.runAsync(() -> {
            for (int i = 0; i < ROUNDS; i++) {
                h.scheduler.advance(Duration.ofSeconds(1));
                h.queues.clearSettling(QueueHarness.room("lounge"));
            }
        });

        AtomicInteger sweeps = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        CompletableFuture<Void> sweeper = CompletableFuture.runAsync(() -> sweepAcrossQueues(sweeps, rejected));

        CompletableFuture.allOf(enqueuer, reporter, timeouts, sweeper).orTimeout(LIMIT.toSeconds(),
            TimeUnit.SECONDS).join();

        await().atMost(LIMIT).untilAsserted(() -> {
            ResourceState state = h.state("lounge");
            assertThat(state.pendingCommandId()).isNull();
            assertThat(h.state("kitchen").pendingCommandId()).isNull();
            assertThat(h.queues.status(last.get()).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.FINAL);
        });
        assertThat(sweeps.get() + rejected.get()).isEqualTo(ROUNDS / 3);
        assertThat(sweeps.get()).isPositive();
        assertThat(h.scheduler.failures()).isEmpty();
        h.queues.shutdown(Duration.ofSeconds(2));
    }

    /**
     * Sweeps two rooms on behalf of a command on a third queue that stays queued or running until its sweeps are
     * done, as all-off does (so the harness clock racing past the outcome store's TTL cannot expire it), while the
     * rooms are being enqueued to, reported to and run: one queue lock at a time, so no lock order to get wrong.
     */
    private void sweepAcrossQueues(AtomicInteger sweeps, AtomicInteger rejected) {
        CommandFamily lighting = CommandFamily.of(TestSpecs.LIGHTING);
        for (int i = 0; i < ROUNDS / 3; i++) {
            CountDownLatch sweepsDone = new CountDownLatch(1);
            try {
                CommandId into = h.enqueue("home", allOff(sweepsDone));
                h.queues.supersedeQueued(QueueHarness.room("lounge"), lighting, into);
                h.queues.supersedeQueued(QueueHarness.room("kitchen"), lighting, into);
                sweeps.incrementAndGet();
            } catch (CommandRejectedException full) {
                assertThat(full.problem().status()).isEqualTo(429);
                rejected.incrementAndGet();
            } finally {
                sweepsDone.countDown();
            }
        }
    }
}
