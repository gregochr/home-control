package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;
import static org.gregochr.home.platform.core.testing.TestPatience.SOCKET;
import static org.gregochr.home.platform.core.testing.TestPatience.SOCKET_SECONDS;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.liveness.Watchdog;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.PolledTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A body that holds a queue's lock for ever (here a spec's {@code covers} hook, which the planner runs under the
 * lock, parked on a latch) must stall only that queue's own commands. Liveness, the watchdog, the shared scheduler,
 * waiters and lookups all carry on, and liveness reports the lock. Every call that could block runs under
 * {@code assertTimeoutPreemptively}, so a regression fails the test instead of hanging the build.
 */
class StuckLockTest {

    /**
     * A hang guard, not a latency assertion and not TestPatience: it only turns a hang into a failure, it is
     * far above what these tests need, and PIT must not shorten it, or a slow mutant would fail on the guard
     * and not on the assertion that should kill it.
     */
    private static final Duration BUDGET = Duration.ofSeconds(10);
    private static final String LOCK = "queue hue:rooms/lounge lock";

    private final ManualTicker ticker = new ManualTicker();
    private final PolledTicker shutdownTicker = new PolledTicker();
    private final QueueHarness h = new QueueHarness(QueueConfig.DEFAULT, shutdownTicker, "lounge");
    private final ResourceId lounge = QueueHarness.room("lounge");
    private final CommandFamily lighting = CommandFamily.of(TestSpecs.LIGHTING);
    private final CountDownLatch parked = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private CommandId first;
    private CompletableFuture<CommandId> stuckEnqueue;

    @BeforeEach
    void setUp() {
        h.clock.tickWith(ticker);
        first = h.enqueue("lounge", TestSpecs.on());
    }

    @AfterEach
    void releaseTheParkedBody() {
        ShutdownRun.closeAll();
        release.countDown();
        threads.shutdown();
    }

    private boolean park(CommandSpec earlier) {
        parked.countDown();
        try {
            release.await(SOCKET_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return false;
    }

    /** Starts an enqueue whose {@code covers} hook parks inside the planner, holding the queue lock. */
    private void holdTheLock() throws InterruptedException {
        FakeCommandSpec parker = FakeCommandSpec.named("parker").family(TestSpecs.LIGHTING).covers(this::park).build();
        stuckEnqueue = CompletableFuture.supplyAsync(() -> h.enqueue("lounge", parker), threads);
        assertThat(parked.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).as("the body is parked").isTrue();
    }

    private Liveness lockCheck() {
        return h.liveness.evaluate().checks().get(LOCK);
    }

    /** Moves the monotonic ticker and the scheduler (whose clock the wall clock follows) together. */
    private void advance(Duration amount) {
        ticker.advance(amount);
        h.scheduler.advance(amount);
    }

    @Test
    void livenessReportsALockHeldForSixtySecondsAndNeverBlocksOnIt() throws Exception {
        holdTheLock();

        assertTimeoutPreemptively(BUDGET, () -> {
            assertThat(lockCheck().healthy()).isTrue();
            ticker.advance(Duration.ofSeconds(60).minusNanos(1));
            assertThat(lockCheck().healthy()).isTrue();
            ticker.advance(Duration.ofNanos(1));
            Liveness failing = lockCheck();
            assertThat(failing.healthy()).isFalse();
            assertThat(failing.reason()).isEqualTo("the queue lock has been held for 60 s");
            assertThat(h.liveness.evaluate().healthy()).isFalse();
        });
    }

    @Test
    void theLockCheckRecoversWhenTheBodyLetsGo() throws Exception {
        holdTheLock();
        ticker.advance(Duration.ofMinutes(2));
        assertThat(assertTimeoutPreemptively(BUDGET, () -> lockCheck().healthy())).isFalse();

        release.countDown();
        stuckEnqueue.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);

        assertThat(lockCheck().healthy()).isTrue();
    }

    @Test
    void theWatchdogStillTicksAndHaltsAWedgedQueue() throws Exception {
        List<Integer> halts = new ArrayList<>();
        Watchdog.withTicker(h.liveness, ticker, h.scheduler, halts::add).start();
        holdTheLock();

        assertTimeoutPreemptively(BUDGET, () -> {
            for (int seconds = 5; seconds <= 115; seconds += 5) {
                advance(Duration.ofSeconds(5));
            }
            assertThat(halts).as("the lock check has failed for 55 s only").isEmpty();
            advance(Duration.ofSeconds(5));
            advance(Duration.ofSeconds(5));
        });

        assertThat(halts).isNotEmpty().containsOnly(Watchdog.HALT_STATUS);
        assertThat(h.scheduler.failures()).isEmpty();
    }

    @Test
    void aWaiterIsAnsweredAtItsDeadlineWhileTheLockIsStuck() throws Exception {
        CompletableFuture<CommandStatus> future = h.queues.outcomes().await(first, Duration.ofSeconds(5));
        holdTheLock();

        assertTimeoutPreemptively(BUDGET, () -> advance(Duration.ofSeconds(5)));

        assertThat(future).isCompleted();
        assertThat(future.get().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
        assertThat(h.scheduler.failures()).isEmpty();
    }

    @Test
    void lookupsOfQueuedCommandsDoNotWaitForTheLock() throws Exception {
        holdTheLock();

        assertTimeoutPreemptively(BUDGET, () -> {
            assertThat(h.queues.status(first).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(h.queues.newerApplied(lounge, lighting, first)).isFalse();
            h.queues.recordApplied(lounge, lighting, first);
            assertThat(h.queues.outcomes().find(first)).isEmpty();
        });
    }

    @Test
    void aSettleTimeoutThatFindsTheLockBusyIsLeftToItsOwnThreadAndTheSchedulerThreadIsFree() throws Exception {
        h.runNext("lounge");
        h.enqueue("lounge", grouper());
        h.runNext("lounge");
        h.enqueue("lounge", TestSpecs.on());
        assertThat(h.desired("lounge", TestSpecs.GROUPING)).isEqualTo("grouped");
        holdTheLock();

        assertTimeoutPreemptively(BUDGET, () -> h.scheduler.advance(QueueConfig.DEFAULT.settleTimeout()));

        assertThat(h.desired("lounge", TestSpecs.GROUPING)).as("the expiry waits for the lock").isEqualTo("grouped");
        release.countDown();
        await().atMost(PATIENCE).untilAsserted(() ->
            assertThat(h.desired("lounge", TestSpecs.GROUPING)).as("expired once the lock was free").isNull());
        assertThat(h.scheduler.failures()).isEmpty();
    }

    @Test
    void aSettleTimeoutThatFindsTheLockFreeExpiresOnTheSchedulerThread() {
        h.runNext("lounge");
        h.enqueue("lounge", grouper());
        h.runNext("lounge");
        assertThat(h.desired("lounge", TestSpecs.GROUPING)).isEqualTo("grouped");

        h.scheduler.advance(QueueConfig.DEFAULT.settleTimeout());

        assertThat(h.desired("lounge", TestSpecs.GROUPING)).isNull();
    }

    private static FakeCommandSpec grouper() {
        return FakeCommandSpec.named("grouper").family(TestSpecs.GROUPING).desired(before -> "grouped").build();
    }

    @Test
    void shutdownGivesUpAStuckQueueInsteadOfHangingOnItsLock() throws Exception {
        holdTheLock();
        ResourceQueue queue = h.queues.queueFor(lounge).orElseThrow();

        ShutdownRun run = new ShutdownRun(h.queues, Duration.ZERO, shutdownTicker);
        run.settle();
        run.advanceAndExpectRunning(CommandQueues.ABORT_BUDGET.minusNanos(1));
        run.advanceAndExpectDone(Duration.ofNanos(1));

        assertThat(queue.isClosed()).isTrue();
        assertThat(h.queues.abandonedWorkers()).isEmpty();
    }

    @Test
    void anInterruptedShutdownThreadStillGivesUpAStuckQueueAtOnceAndKeepsItsInterruptFlag() throws Exception {
        holdTheLock();
        ResourceQueue queue = h.queues.queueFor(lounge).orElseThrow();

        java.util.concurrent.atomic.AtomicBoolean flagKept = new java.util.concurrent.atomic.AtomicBoolean();
        PolledTicker steppingTicker = new PolledTicker(Duration.ofMillis(100));
        Thread caller = new Thread(() -> {
            Thread.currentThread().interrupt();
            queue.abort(Deadline.after(steppingTicker, CommandQueues.ABORT_BUDGET));
            flagKept.set(Thread.currentThread().isInterrupted());
        });
        caller.start();
        caller.join(BUDGET.toMillis());

        assertThat(caller.isAlive()).isFalse();
        assertThat(flagKept).isTrue();
        assertThat(queue.isClosed()).isTrue();
        // At once: the ticker steps 100 ms a read, so the 1 s budget is spent in about ten reads, one 1 ms slice
        // each, and not one read more than the budget needs.
        long needed = CommandQueues.ABORT_BUDGET.dividedBy(Duration.ofMillis(100));
        assertThat(steppingTicker.reads()).isBetween(needed, needed + 3);
    }

    @Test
    void waitingForIdleGivesUpOnAStuckLockAfterTheTimeAllowed() throws Exception {
        holdTheLock();
        ResourceQueue queue = h.queues.queueFor(lounge).orElseThrow();

        boolean idle = assertTimeoutPreemptively(BUDGET, () -> queue.awaitIdle(TimeUnit.MILLISECONDS.toNanos(20)));

        assertThat(idle).isFalse();
    }

    @Test
    void anIdleWorkerWaitingForWorkIsNotMistakenForOneHoldingTheLock() {
        h.runNext("lounge");
        h.queues.start();
        ResourceQueue queue = h.queues.queueFor(lounge).orElseThrow();
        await().atMost(PATIENCE).until(() -> queue.workerThread().getState() == Thread.State.WAITING);

        ticker.advance(Duration.ofMinutes(10));

        assertThat(lockCheck().healthy()).isTrue();
        assertThat(queue.lockHeldSince()).isEmpty();
        h.queues.shutdown(Duration.ofSeconds(1));
    }

    @Test
    void aThreadWaitingForIdleIsNotMistakenForOneHoldingTheLock() throws Exception {
        ResourceQueue queue = h.queues.queueFor(lounge).orElseThrow();
        AtomicReference<Thread> waiter = new AtomicReference<>();
        CompletableFuture<Boolean> waiting = CompletableFuture.supplyAsync(() -> {
            waiter.set(Thread.currentThread());
            try {
                return queue.awaitIdle(SOCKET.toNanos());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }, threads);
        await().atMost(PATIENCE).until(() -> waiter.get() != null
            && waiter.get().getState() == Thread.State.TIMED_WAITING);

        ticker.advance(Duration.ofMinutes(10));

        assertThat(lockCheck().healthy()).isTrue();
        h.runNext("lounge");
        assertThat(waiting.get(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
    }
}
