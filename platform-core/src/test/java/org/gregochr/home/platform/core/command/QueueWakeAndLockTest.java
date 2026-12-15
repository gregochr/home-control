package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;

/**
 * Waiters complete only because the queue wakes them after each change, idle and work waits are released, and no
 * operation leaves the queue lock held: each check runs on another thread, which would block forever on a leaked
 * lock.
 */
class QueueWakeAndLockTest {

    /** Handed to the outcome store and never waited out in real time: virtual time, not patience. */
    private static final Duration WAIT = Duration.ofSeconds(10);

    private final QueueHarness h = new QueueHarness("lounge", "kitchen");
    private final ResourceId lounge = QueueHarness.room("lounge");

    private ResourceQueue queue() {
        return h.queues.queueFor(lounge).orElseThrow();
    }

    private void assertLockFree() {
        CompletableFuture<Void> other = CompletableFuture.runAsync(() -> {
            queue().live(new CommandId(new UUID(0, 99)));
            queue().runningSince();
            queue().headWaitingSince();
            h.store.get(lounge);
            h.store.seq();
        });
        assertThat(other.orTimeout(PATIENCE.toSeconds(), TimeUnit.SECONDS)).succeedsWithin(PATIENCE.plusSeconds(5));
    }

    @Test
    void aCancelOutCompletesAWaiterThroughTheWakeInEnqueue() {
        CommandId first = h.enqueue("lounge", TestSpecs.toggle());
        CompletableFuture<CommandStatus> future = h.queues.outcomes().await(first, WAIT);
        assertThat(future).isNotDone();

        h.enqueue("lounge", TestSpecs.toggle());

        assertThat(future).isCompleted();
        assertLockFree();
    }

    @Test
    void aFinishedCommandCompletesItsWaiterThroughTheWakeInFinish() {
        CommandId id = h.enqueue("lounge", TestSpecs.on());
        CompletableFuture<CommandStatus> future = h.queues.outcomes().await(id, WAIT);

        h.runNext("lounge");

        assertThat(Bounded.result(future).outcome()).isEqualTo(new Outcome.Succeeded(false, null));
        assertLockFree();
    }

    @Test
    void aStaleDropCompletesItsWaiterThroughTheWakeInRunNext() {
        CommandId id = h.enqueue("lounge", TestSpecs.favourite());
        CompletableFuture<CommandStatus> future = h.queues.outcomes().await(id, WAIT);
        h.scheduler.advance(TestSpecs.FIVE_SECONDS.plusMillis(1));
        assertThat(future).isNotDone();

        h.runNext("lounge");

        assertThat(Bounded.result(future).outcome()).isEqualTo(new Outcome.DroppedStale());
        assertLockFree();
    }

    @Test
    void anAbortCompletesItsWaitersThroughTheWakeAndReleasesTheLock() {
        CommandId id = h.enqueue("lounge", TestSpecs.on());
        CompletableFuture<CommandStatus> future = h.queues.outcomes().await(id, WAIT);

        QueueAborts.abort(h, "lounge");

        assertThat(Bounded.result(future).outcome()).isEqualTo(new Outcome.DroppedStale());
        assertLockFree();
    }

    @Test
    void anAbortAloneWakesAnIdleWorkerSoItStops() {
        h.queues.start();
        Thread worker = queue().workerThread();
        await().atMost(PATIENCE).until(() -> worker.getState() == Thread.State.WAITING);

        QueueAborts.abort(h, "lounge");

        await().atMost(PATIENCE).until(() -> !worker.isAlive());
    }

    @Test
    void awaitIdleSaysWhetherTheQueueIsIdleAndNeverWaitsForNothing() throws InterruptedException {
        assertThat(queue().awaitIdle(0)).isTrue();
        h.enqueue("lounge", TestSpecs.on());

        assertThat(queue().awaitIdle(0)).isFalse();
        assertThat(queue().awaitIdle(1_000_000)).isFalse();
        h.runNext("lounge");
        assertThat(queue().awaitIdle(1_000_000)).isTrue();
        assertLockFree();
    }

    @Test
    void anEnqueueThatCancelsTheLastQueuedCommandWakesAnIdleWaiterAtOnce() {
        h.enqueue("lounge", TestSpecs.toggle());
        CompletableFuture<Boolean> idle = new CompletableFuture<>();
        Thread waiter = Thread.ofPlatform().name("idle-waiter").start(() -> {
            try {
                idle.complete(queue().awaitIdle(Duration.ofMinutes(10).toNanos()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                idle.completeExceptionally(e);
            }
        });
        try {
            await().atMost(PATIENCE).until(() -> waiter.getState() == Thread.State.TIMED_WAITING);

            h.enqueue("lounge", TestSpecs.toggle());

            // READS, not PATIENCE: a wake is a signal, not I/O, and a missed one must fail inside PIT's own timeout.
            assertThat(idle).succeedsWithin(TestPatience.READS).isEqualTo(true);
        } finally {
            waiter.interrupt();
            Bounded.join(waiter);
        }
    }

    @Test
    void awaitWorkReturnsAtOnceWhenACommandIsQueuedOrTheQueueIsClosed() {
        h.enqueue("lounge", TestSpecs.on());
        CompletableFuture<Void> queuedWork = CompletableFuture.runAsync(() -> {
            try {
                queue().awaitWork();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertThat(queuedWork.orTimeout(PATIENCE.toSeconds(), TimeUnit.SECONDS))
            .succeedsWithin(PATIENCE.plusSeconds(5));

        QueueAborts.abort(h, "lounge");
        CompletableFuture<Void> closedWork = CompletableFuture.runAsync(() -> {
            try {
                queue().awaitWork();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertThat(closedWork.orTimeout(PATIENCE.toSeconds(), TimeUnit.SECONDS))
            .succeedsWithin(PATIENCE.plusSeconds(5));
        assertLockFree();
    }

    @Test
    void interruptingAWorkerThatWasNeverStartedIsHarmless() {
        queue().interruptWorker();

        assertThat(queue().workerThread()).isNull();
    }

    @Test
    void settlingTimeoutsReportsAndClearsLeaveTheLockFree() {
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");
        h.scheduler.advance(Duration.ofSeconds(3));
        assertLockFree();

        h.report("lounge", Map.of("lighting", "off"));
        assertLockFree();

        h.queues.clearSettling(lounge);
        assertLockFree();
    }

    @Test
    void takingAndFinishingCommandsLeaveTheLockFree() {
        h.enqueue("lounge", TestSpecs.favourite());
        assertLockFree();
        h.scheduler.advance(TestSpecs.FIVE_SECONDS.plusMillis(1));
        h.runNext("lounge");
        assertLockFree();
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");
        assertLockFree();
        assertThat(h.runNext("lounge")).isFalse();
        assertLockFree();
    }

    @Test
    void aCommandOnAnotherQueueIsFoundByStatus() {
        CommandId id = h.enqueue("kitchen", TestSpecs.on());

        assertThat(h.queues.status(id).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
        assertThat(h.queues.status(id).orElseThrow().command()).isEqualTo("on");
    }
}
