package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.PolledTicker;
import org.gregochr.home.platform.core.testing.Stubborn;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class ShutdownTest {

    private final PolledTicker ticker = new PolledTicker();
    private final QueueHarness h = new QueueHarness(QueueConfig.DEFAULT, ticker, "lounge", "kitchen");
    private final AtomicBoolean release = new AtomicBoolean();
    private final CountDownLatch started = new CountDownLatch(1);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(CommandQueues.class);

    @BeforeEach
    void captureLogs() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void cleanUp() {
        ShutdownRun.closeAll();
        release.set(true);
        logger.detachAppender(logs);
        logs.stop();
    }

    /** An executor that ignores interruption until the test releases it. */
    private Outcome.Executed stuck(QueuedCommand command, ExecutionContext context) {
        started.countDown();
        Stubborn.spinUntil(release::get);
        return new Outcome.Succeeded(false, null);
    }

    @Test
    void queuesThatFinishInTimeDrainFullyAndThenRefuseNewCommands() {
        CommandId first = h.enqueue("lounge", TestSpecs.favourite());
        CommandId second = h.enqueue("lounge", TestSpecs.on());
        CommandId third = h.enqueue("kitchen", TestSpecs.on());
        h.queues.start();

        h.queues.shutdown(Duration.ofSeconds(10));

        for (CommandId id : List.of(first, second, third)) {
            assertThat(h.outcome(id)).isEqualTo(new Outcome.Succeeded(false, null));
        }
        assertThatThrownBy(() -> h.enqueue("lounge", TestSpecs.on())).isInstanceOfSatisfying(
            CommandRejectedException.class, e -> assertThat(e.problem().type()).isEqualTo(ProblemType.SHUTTING_DOWN));
        assertThat(h.queues.abandonedWorkers()).isEmpty();
    }

    @Test
    void whatIsStillQueuedAtTheDrainDeadlineIsDroppedAndTheRunningCommandIsAbandoned() throws InterruptedException {
        h.behaviour = (command, context) -> {
            started.countDown();
            new CountDownLatch(1).await();
            return new Outcome.Succeeded(false, null);
        };
        CommandId running = h.enqueue("lounge", TestSpecs.on());
        CommandId queued = h.enqueue("lounge", TestSpecs.group());
        CommandId other = h.enqueue("lounge", TestSpecs.setVolume(3));
        h.queues.start();
        assertThat(started.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();

        ShutdownRun run = new ShutdownRun(h.queues, Duration.ofMillis(300), ticker);
        run.advanceAndExpectRunning(Duration.ofMillis(300).minusNanos(1));
        run.advanceAndExpectDone(Duration.ofNanos(1));

        for (CommandId id : List.of(queued, other)) {
            assertThat(h.outcome(id)).isEqualTo(new Outcome.DroppedStale());
        }
        assertThat(h.outcome(running)).isEqualTo(new Outcome.Abandoned());
        assertThat(h.state("lounge").pendingCommandId()).isNull();
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(h.queues.queueFor(QueueHarness.room("lounge"))
            .orElseThrow().workerThread().isAlive()).isFalse());
        assertThat(h.outcome(running)).isEqualTo(new Outcome.Abandoned());
        assertThat(h.seen).hasSize(1);
    }

    @Test
    void anExecutorThatIgnoresInterruptionCannotHoldShutdownAndItsLateResultIsIgnored() throws InterruptedException {
        h.behaviour = this::stuck;
        CommandId id = h.enqueue("lounge", TestSpecs.on());
        h.queues.start();
        assertThat(started.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();

        ShutdownRun run = new ShutdownRun(h.queues, Duration.ofMillis(200), ticker);
        run.advanceAndExpectRunning(Duration.ofMillis(200).minusNanos(1));
        run.advanceAndExpectRunning(Duration.ofNanos(1));
        run.advanceAndExpectRunning(CommandQueues.JOIN_BUDGET.minusNanos(1));
        run.advanceAndExpectDone(Duration.ofNanos(1));
        assertThat(h.outcome(id)).isEqualTo(new Outcome.Abandoned());
        // Only the stuck worker is abandoned: the kitchen has no worker at all, and that must not break the join.
        assertThat(h.queues.abandonedWorkers()).containsExactly(QueueHarness.room("lounge"));
        assertThat(logs.list).noneMatch(event -> event.getLevel() == Level.ERROR);
        assertThat(run.interruptFlagKept()).as("a shutdown that was not interrupted leaves no interrupt").isFalse();
        assertThat(logs.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("hue:rooms/lounge").contains("abandoned");
        });

        release.set(true);
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(h.queues.queueFor(QueueHarness.room("lounge"))
            .orElseThrow().workerThread().isAlive()).isFalse());
        assertThat(h.outcome(id)).isEqualTo(new Outcome.Abandoned());
        assertThat(h.state("lounge").desired()).isNull();
    }

    @Test
    void theJoinBudgetIsSharedSoTwoStuckWorkersStillReturnWithinTwoSeconds() throws InterruptedException {
        CountDownLatch both = new CountDownLatch(2);
        h.behaviour = (command, context) -> {
            both.countDown();
            return stuck(command, context);
        };
        h.enqueue("lounge", TestSpecs.on());
        h.enqueue("kitchen", TestSpecs.on());
        h.queues.start();
        assertThat(both.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();

        ShutdownRun run = new ShutdownRun(h.queues, Duration.ofMillis(100), ticker);
        run.advanceAndExpectRunning(Duration.ofMillis(100));
        run.advanceAndExpectRunning(CommandQueues.JOIN_BUDGET.minusNanos(1));
        run.advanceAndExpectDone(Duration.ofNanos(1));
        assertThat(h.queues.abandonedWorkers()).containsExactlyInAnyOrder(QueueHarness.room("lounge"),
            QueueHarness.room("kitchen"));
    }

    @Test
    void aHeadStillQueuedWhenTheQueueIsAbortedIsDroppedAndNeverRun() {
        CommandId id = h.enqueue("lounge", TestSpecs.favourite());

        QueueAborts.abort(h, "lounge");

        assertThat(h.runNext("lounge")).isFalse();
        assertThat(h.outcome(id)).isEqualTo(new Outcome.DroppedStale());
        assertThat(h.seen).isEmpty();
    }

    @Test
    void aHeadAlreadyTakenWhenTheQueueIsAbortedRunsButIsRecordedAbandonedAndItsResultIsIgnored() {
        h.behaviour = (command, context) -> {
            QueueAborts.abort(h, "lounge");
            return new Outcome.Succeeded(false, 5);
        };
        CommandId id = h.enqueue("lounge", TestSpecs.setVolume(3));

        h.runNext("lounge");

        assertThat(h.seen).hasSize(1);
        assertThat(h.outcome(id)).isEqualTo(new Outcome.Abandoned());
        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void aHeadTakenAtTheDeadlineGetsExactlyOneOutcomeConsistentWithWhetherItRan() {
        for (int i = 0; i < 20; i++) {
            QueueHarness round = new QueueHarness("lounge");
            CommandId id = round.enqueue("lounge", TestSpecs.favourite());
            round.queues.start();
            round.queues.shutdown(Duration.ZERO);
            CommandStatus status = round.queues.status(id).orElseThrow();
            assertThat(status.phase()).isEqualTo(CommandStatus.Phase.FINAL);
            if (round.seen.isEmpty()) {
                assertThat(status.outcome()).isEqualTo(new Outcome.DroppedStale());
            } else {
                assertThat(round.seen).hasSize(1);
                assertThat(status.outcome()).isIn(new Outcome.Abandoned(), new Outcome.Succeeded(false, null));
            }
            assertThat(round.state("lounge").pendingCommandId()).isNull();
        }
    }

    /** The boundary tests read these constants, so the documented budgets are pinned here as literals. */
    /** A queue that was never started has no worker thread: the join passes it by, and nothing is abandoned. */
    @Test
    void queuesThatWereNeverStartedHaveNoWorkerAndShutdownPassesThemByWithoutAnError() throws InterruptedException {
        CommandId queued = h.enqueue("lounge", TestSpecs.on());
        assertThat(h.queues.queueFor(QueueHarness.room("lounge")).orElseThrow().workerThread()).isNull();

        ShutdownRun run = new ShutdownRun(h.queues, Duration.ZERO, ticker);
        run.awaitDone();

        assertThat(logs.list).noneMatch(event -> event.getLevel().isGreaterOrEqual(Level.WARN));
        assertThat(h.queues.abandonedWorkers()).isEmpty();
        assertThat(h.outcome(queued)).isEqualTo(new Outcome.DroppedStale());
    }

    /**
     * The run's constructor must not return while the shutdown thread has taken no deadline from the ticker yet: a
     * move made then would become the deadline's start, not elapsed time. The first read is parked after it is
     * sampled and before it is counted; the constructor must still be waiting.
     */
    @Test
    void aShutdownRunIsNotHandedBackBeforeTheShutdownHasSampledItsFirstDeadline() throws Exception {
        CountDownLatch parked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ticker.beforeCounted(() -> {
            parked.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        CompletableFuture<ShutdownRun> constructing = CompletableFuture
            .supplyAsync(() -> new ShutdownRun(h.queues, Duration.ofMillis(200), ticker));
        assertThat(parked.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();

        await().during(Duration.ofMillis(300)).atMost(PATIENCE).until(() -> !constructing.isDone());
        ticker.beforeCounted(() -> { });
        release.countDown();

        assertThat(constructing.get(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isNotNull();
    }

    /** The public constructor wires the real clock: a stuck worker is given up on in real time. */
    @Test
    void throughThePublicConstructorAStuckWorkerIsAbandonedWithinThePatienceOfARealShutdown() throws Exception {
        QueueHarness real = QueueHarness.onTheSystemTicker(QueueConfig.DEFAULT, "lounge");
        real.behaviour = this::stuck;
        real.enqueue("lounge", TestSpecs.on());
        real.queues.start();
        assertThat(started.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();

        Thread shutdown = new Thread(() -> real.queues.shutdown(Duration.ZERO), "test-real-shutdown");
        shutdown.setDaemon(true);
        shutdown.start();
        shutdown.join(PATIENCE.toMillis());

        assertThat(shutdown.isAlive()).as("a real shutdown ended within its budgets").isFalse();
        assertThat(real.queues.abandonedWorkers()).containsExactly(QueueHarness.room("lounge"));
    }

    @Test
    void theAbortAndJoinBudgetsAreOneAndTwoSeconds() {
        assertThat(CommandQueues.ABORT_BUDGET).isEqualTo(Duration.ofSeconds(1));
        assertThat(CommandQueues.JOIN_BUDGET).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void shutdownNeverThrowsEvenWhenAHookDoes() {
        AtomicBoolean boom = new AtomicBoolean();
        h.enqueue("lounge", new ExplodingSpec(boom));
        boom.set(true);

        assertThatCode(() -> h.queues.shutdown(Duration.ZERO)).doesNotThrowAnyException();

        assertThat(logs.list).anySatisfy(event -> assertThat(event.getFormattedMessage())
            .startsWith("Queue shutdown failed"));
        assertThatThrownBy(() -> h.enqueue("kitchen", TestSpecs.on())).isInstanceOf(CommandRejectedException.class);
    }

    @Test
    void anInterruptedCallerStopsDrainingAtOnceAndKeepsItsInterruptFlag() throws InterruptedException {
        CommandId id = h.enqueue("lounge", TestSpecs.on());

        // The ticker never moves, so a drain that went on to its 30 s deadline would never end.
        ShutdownRun run = new ShutdownRun(h.queues, Duration.ofSeconds(30), ticker, true);
        run.awaitDone();

        assertThat(run.interruptFlagKept()).isTrue();
        assertThat(h.outcome(id)).isEqualTo(new Outcome.DroppedStale());
    }

    @Test
    void anInterruptedCallerStillWaitsOutTheJoinBudgetForAStuckWorkerAndKeepsItsInterruptFlag()
            throws InterruptedException {
        h.behaviour = this::stuck;
        h.enqueue("lounge", TestSpecs.on());
        h.queues.start();
        assertThat(started.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();

        ShutdownRun run = new ShutdownRun(h.queues, Duration.ofMillis(100), ticker, true);
        run.settle();
        run.advanceAndExpectRunning(CommandQueues.JOIN_BUDGET.minusNanos(1));
        run.advanceAndExpectDone(Duration.ofNanos(1));

        assertThat(run.interruptFlagKept()).isTrue();
        assertThat(h.queues.abandonedWorkers()).contains(QueueHarness.room("lounge"));
        assertThat(logs.list).anySatisfy(event -> assertThat(event.getFormattedMessage())
            .startsWith("The worker for hue:rooms/lounge did not stop"));
    }

    @Test
    void anInterruptDuringTheJoinDoesNotEndItEarlyAndIsPutBack() throws InterruptedException {
        h.behaviour = this::stuck;
        h.enqueue("lounge", TestSpecs.on());
        h.queues.start();
        assertThat(started.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        ShutdownRun run = new ShutdownRun(h.queues, Duration.ZERO, ticker);
        run.settle();

        run.interrupt();
        run.advanceAndExpectRunning(Duration.ZERO);
        run.advanceAndExpectRunning(CommandQueues.JOIN_BUDGET.minusNanos(1));
        run.advanceAndExpectDone(Duration.ofNanos(1));

        assertThat(run.interruptFlagKept()).isTrue();
        assertThat(h.queues.abandonedWorkers()).contains(QueueHarness.room("lounge"));
    }

    @Test
    void theDrainDeadlineIsSharedByAllQueuesNotGivenToEachInTurn() throws InterruptedException {
        h.behaviour = (command, context) -> {
            started.countDown();
            new CountDownLatch(1).await();
            return new Outcome.Succeeded(false, null);
        };
        h.enqueue("lounge", TestSpecs.on());
        h.enqueue("kitchen", TestSpecs.on());
        h.queues.start();
        assertThat(started.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();

        ShutdownRun run = new ShutdownRun(h.queues, Duration.ofMillis(400), ticker);
        run.advanceAndExpectRunning(Duration.ofMillis(400).minusNanos(1));
        run.advanceAndExpectDone(Duration.ofNanos(1));
    }
}
