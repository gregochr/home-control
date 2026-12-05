package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.state.ResourceState;
import org.junit.jupiter.api.Test;

/**
 * Concurrent enqueues, reports and settle timeouts on one resource, with a real worker. A lock-order mistake between
 * the queue lock and the state-store lock shows up as a deadlock, which the timeout turns into a failure.
 */
class LockOrderStressTest {

    private static final Duration LIMIT = Duration.ofSeconds(60);
    private static final int ROUNDS = 3000;

    private final QueueHarness h = new QueueHarness("lounge", "kitchen");

    @Test
    void enqueueReportAndSettleTimeoutsTogetherNeitherDeadlockNorLoseCommands() {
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

        CompletableFuture<Void> sweeper = CompletableFuture.runAsync(this::sweepAcrossQueues);

        CompletableFuture.allOf(enqueuer, reporter, timeouts, sweeper).orTimeout(LIMIT.toSeconds(),
            TimeUnit.SECONDS).join();

        await().atMost(LIMIT).untilAsserted(() -> {
            ResourceState state = h.state("lounge");
            assertThat(state.pendingCommandId()).isNull();
            assertThat(h.state("kitchen").pendingCommandId()).isNull();
            assertThat(h.queues.status(last.get()).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.FINAL);
        });
        assertThat(h.scheduler.failures()).isEmpty();
        h.queues.shutdown(Duration.ofSeconds(2));
    }

    /**
     * Sweeps each room on behalf of a command on the other one, as all-off does, while both queues are being
     * enqueued to, reported to and run: one queue lock at a time, so no lock order to get wrong.
     */
    private void sweepAcrossQueues() {
        CommandFamily lighting = CommandFamily.of(TestSpecs.LIGHTING);
        for (int i = 0; i < ROUNDS / 3; i++) {
            try {
                CommandId into = h.enqueue("kitchen", i % 2 == 0 ? TestSpecs.off() : TestSpecs.on());
                h.queues.supersedeQueued(QueueHarness.room("lounge"), lighting, into);
                h.queues.supersedeQueued(QueueHarness.room("kitchen"), lighting, into);
            } catch (CommandRejectedException full) {
                assertThat(full.problem().status()).isEqualTo(429);
            }
        }
    }
}
