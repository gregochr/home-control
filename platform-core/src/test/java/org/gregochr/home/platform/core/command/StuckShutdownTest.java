package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;
import static org.gregochr.home.platform.core.testing.TestPatience.SOCKET_SECONDS;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.gregochr.home.platform.core.testing.PolledTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * Shutdown of queues whose lock is held for ever (a spec's {@code covers} hook, which the planner runs under the
 * lock, parked on a latch), and of queues whose lock is only briefly busy. Every command ends with a final outcome;
 * a stuck queue costs the shared abort budget, not a second of its own; and an interrupted shutdown thread does not
 * make a healthy queue look stuck.
 */
class StuckShutdownTest {

    private final PolledTicker ticker = new PolledTicker();
    private final QueueHarness h = new QueueHarness(QueueConfig.DEFAULT, ticker, "lounge", "kitchen", "hall", "study");
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger queueLogger = (Logger) LoggerFactory.getLogger(ResourceQueue.class);
    private final CountDownLatch release = new CountDownLatch(1);
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final List<CompletableFuture<CommandId>> stuckEnqueues = new ArrayList<>();

    @BeforeEach
    void captureLogs() {
        logs.start();
        queueLogger.addAppender(logs);
    }

    @AfterEach
    void releaseTheParkedBodies() {
        ShutdownRun.closeAll();
        release.countDown();
        threads.shutdown();
        queueLogger.detachAppender(logs);
        logs.stop();
    }

    /**
     * Shuts down with no drain on a ticker the test moves, and shows the abort waits for a stuck lock for exactly
     * {@link CommandQueues#ABORT_BUDGET}: still waiting 1 ns before it, given up at it.
     */
    private void shutDownGivingUpOnTheStuckLocks() throws InterruptedException {
        ShutdownRun run = new ShutdownRun(h.queues, Duration.ZERO, ticker);
        run.settle();
        run.advanceAndExpectRunning(CommandQueues.ABORT_BUDGET.minusNanos(1));
        run.advanceAndExpectDone(Duration.ofNanos(1));
    }

    private long stuckQueueErrors() {
        return logs.list.stream().filter(event -> event.getLevel() == Level.ERROR
            && event.getFormattedMessage().contains("is stuck")).count();
    }

    private boolean park(CountDownLatch parked) {
        parked.countDown();
        try {
            release.await(SOCKET_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return false;
    }

    /** Parks a body inside the planner of each room's queue, holding that queue's lock until {@code release}. */
    private void holdTheLocks(String... rooms) throws InterruptedException {
        CountDownLatch parked = new CountDownLatch(rooms.length);
        for (String room : rooms) {
            FakeCommandSpec parker = FakeCommandSpec.named("parker").family(TestSpecs.LIGHTING)
                .covers(earlier -> park(parked)).build();
            stuckEnqueues.add(CompletableFuture.supplyAsync(() -> h.enqueue(room, parker), threads));
        }
        assertThat(parked.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).as("every body is parked").isTrue();
    }

    private CommandId firstOn(String room) {
        return h.enqueue(room, TestSpecs.on());
    }

    @Test
    void aQueueWhoseLockIsStuckStillGivesItsQueuedCommandsAFinalOutcome() throws Exception {
        CommandId queued = firstOn("lounge");
        holdTheLocks("lounge");

        shutDownGivingUpOnTheStuckLocks();

        CommandStatus status = h.queues.status(queued).orElseThrow();
        assertThat(status.phase()).isEqualTo(CommandStatus.Phase.FINAL);
        assertThat(status.outcome()).isInstanceOf(Outcome.DroppedStale.class);
        assertThat(h.queues.outcomes().find(queued)).isPresent();
    }

    @Test
    void theRunningCommandOfAStuckQueueIsAbandonedAndItsLateResultIsIgnored() throws Exception {
        CountDownLatch inBody = new CountDownLatch(1);
        CountDownLatch finishBody = new CountDownLatch(1);
        h.behaviour = (command, context) -> {
            inBody.countDown();
            finishBody.await();
            return new Outcome.Succeeded(false, null);
        };
        CommandId running = firstOn("lounge");
        Thread worker = Thread.ofVirtual().start(() -> h.runNext("lounge"));
        assertThat(inBody.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        CommandId queued = firstOn("lounge");
        holdTheLocks("lounge");

        shutDownGivingUpOnTheStuckLocks();
        finishBody.countDown();
        release.countDown();
        worker.join(PATIENCE.toMillis());

        assertThat(worker.isAlive()).isFalse();
        assertThat(h.queues.status(running).orElseThrow().outcome()).isInstanceOf(Outcome.Abandoned.class);
        assertThat(h.queues.status(queued).orElseThrow().outcome()).isInstanceOf(Outcome.DroppedStale.class);
    }

    @Test
    void anEnqueueThatWasPlanningWhenAbortGaveUpIsRefusedAndNeverLeftQueued() throws Exception {
        firstOn("lounge");
        holdTheLocks("lounge");
        shutDownGivingUpOnTheStuckLocks();

        release.countDown();

        assertThatThrownBy(() -> stuckEnqueues.getFirst().get(PATIENCE.toSeconds(), TimeUnit.SECONDS))
            .hasCauseInstanceOf(CommandRejectedException.class);
        ResourceQueue queue = h.queues.queueFor(QueueHarness.room("lounge")).orElseThrow();
        assertThat(queue.headWaitingSince()).as("nothing was left queued behind the closed queue").isEmpty();
        assertThat(h.state("lounge").pendingCommandId()).isNull();
    }

    @Test
    void shutdownSharesOneAbortBudgetAcrossAllTheStuckQueues() throws Exception {
        for (String room : List.of("lounge", "kitchen", "hall", "study")) {
            firstOn(room);
        }
        holdTheLocks("lounge", "kitchen", "hall", "study");

        // One shared budget: had each queue its own, the second would still be waiting after the first gave up.
        shutDownGivingUpOnTheStuckLocks();

        assertThat(stuckQueueErrors()).isEqualTo(4);
        for (String room : List.of("lounge", "kitchen", "hall", "study")) {
            assertThat(h.queues.queueFor(QueueHarness.room(room)).orElseThrow().isClosed()).isTrue();
        }
    }

    @Test
    void anInterruptedShutdownWaitsOutABrieflyBusyLockInsteadOfCallingTheQueueStuck() throws Exception {
        CommandId queued = firstOn("lounge");
        holdTheLocks("lounge");

        ShutdownRun run = new ShutdownRun(h.queues, Duration.ZERO, ticker, true);
        run.settle();
        run.advanceAndExpectRunning(CommandQueues.ABORT_BUDGET.minusNanos(1));
        release.countDown();
        run.awaitDone();

        assertThat(run.interruptFlagKept()).as("the interrupt is put back").isTrue();
        assertThat(stuckQueueErrors()).as("the lock was had within the budget, so the queue was not given up").isZero();
        assertThat(h.queues.abandonedWorkers()).isEmpty();
        assertThat(h.state("lounge").pendingCommandId()).isNull();
        assertThat(h.queues.status(queued).orElseThrow().outcome()).isInstanceOf(Outcome.DroppedStale.class);
    }

    @Test
    void anAbortOfABusyQueueKeepsWaitingForItsLockUntilItsDeadlineAndDoesNotGiveUpAtOnce() throws Exception {
        CommandId queued = firstOn("lounge");
        holdTheLocks("lounge");
        ResourceQueue queue = h.queues.queueFor(QueueHarness.room("lounge")).orElseThrow();
        PolledTicker frozen = new PolledTicker();

        // The ticker is frozen, so the deadline can never be reached: the abort ends only when the lock is let go.
        // It is released only once the abort thread has read the ticker several times, that is, is really waiting;
        // a zero budget would have ended it (as stuck) before then.
        AtomicBoolean ended = new AtomicBoolean();
        CompletableFuture<Void> aborting = CompletableFuture.runAsync(() -> {
            queue.abort(Deadline.after(frozen, CommandQueues.ABORT_BUDGET));
            ended.set(true);
        }, threads);
        frozen.awaitReads(6, ended::get);
        assertThat(ended).as("still waiting for the lock after several reads").isFalse();
        release.countDown();
        aborting.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);

        assertThat(stuckQueueErrors()).isZero();
        assertThat(h.queues.status(queued).orElseThrow().outcome()).isInstanceOf(Outcome.DroppedStale.class);
    }

    @Test
    void aLockStillBusyWhenTheBudgetIsReachedMakesAnInterruptedShutdownGiveTheQueueUp() throws Exception {
        CommandId queued = firstOn("lounge");
        holdTheLocks("lounge");

        ShutdownRun run = new ShutdownRun(h.queues, Duration.ZERO, ticker, true);
        run.settle();
        run.advanceAndExpectRunning(CommandQueues.ABORT_BUDGET.minusNanos(1));
        run.advanceAndExpectDone(Duration.ofNanos(1));

        assertThat(run.interruptFlagKept()).isTrue();
        assertThat(stuckQueueErrors()).isEqualTo(1);
        assertThat(h.queues.status(queued).orElseThrow().outcome()).isInstanceOf(Outcome.DroppedStale.class);
    }

    @Test
    void anInterruptedShutdownStillJoinsAWorkerThatIsSlowToStop() throws Exception {
        h.queues.start();
        ResourceQueue queue = h.queues.queueFor(QueueHarness.room("lounge")).orElseThrow();
        await().atMost(PATIENCE).until(() -> queue.workerThread().getState() == Thread.State.WAITING);
        AtomicBoolean flagKept = new AtomicBoolean();
        Thread caller = new Thread(() -> {
            Thread.currentThread().interrupt();
            h.queues.shutdown(Duration.ZERO);
            flagKept.set(Thread.currentThread().isInterrupted());
        });

        caller.start();
        caller.join(PATIENCE.toMillis());

        assertThat(caller.isAlive()).isFalse();
        assertThat(flagKept).isTrue();
        assertThat(queue.workerThread().isAlive()).as("joined, not abandoned").isFalse();
        assertThat(h.queues.abandonedWorkers()).isEmpty();
    }

    @Test
    void aSettleExpiryThatArrivesAfterTheQueueIsClosedPublishesNothing() {
        h.runNext("lounge");
        h.enqueue("lounge", FakeCommandSpec.named("grouper").family(TestSpecs.GROUPING)
            .desired(before -> "grouped").build());
        h.runNext("lounge");
        assertThat(h.desired("lounge", TestSpecs.GROUPING)).isEqualTo("grouped");
        QueueAborts.abort(h, "lounge");

        h.scheduler.advance(QueueConfig.DEFAULT.settleTimeout());

        assertThat(h.desired("lounge", TestSpecs.GROUPING)).as("expiry did not publish").isEqualTo("grouped");
        assertThat(h.scheduler.failures()).isEmpty();
    }
}
