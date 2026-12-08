package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A thread that holds a queue's lock stalls in a spec hook, shutdown gives up on the lock and settles the queue's
 * commands without it, and then the hook returns. Whatever the holder does next must not accept a command that has
 * no outcome, run a command that was already settled, overwrite a real result, or write a stale pending id back.
 */
class AbandonedHolderTest {

    private static final Duration PATIENCE = Duration.ofSeconds(20);
    private static final Duration BUDGET = Duration.ofSeconds(10);

    private final QueueHarness h = new QueueHarness("lounge");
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
                    release.await(PATIENCE.toSeconds(), TimeUnit.SECONDS);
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
}
