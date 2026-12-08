package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class ShutdownTest {

    private static final Duration PATIENCE = Duration.ofSeconds(20);

    private final QueueHarness h = new QueueHarness("lounge", "kitchen");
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
        release.set(true);
        logger.detachAppender(logs);
        logs.stop();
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

    private static long elapsedMillis(Runnable action) {
        long start = System.nanoTime();
        action.run();
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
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
        assertThat(started.await(20, TimeUnit.SECONDS)).isTrue();

        long millis = elapsedMillis(() -> h.queues.shutdown(Duration.ofMillis(300)));

        assertThat(millis).isGreaterThanOrEqualTo(300).isLessThan(300 + 2000);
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
        assertThat(started.await(20, TimeUnit.SECONDS)).isTrue();

        long millis = elapsedMillis(() -> h.queues.shutdown(Duration.ofMillis(200)));

        assertThat(millis).isLessThan(200 + 2000 + 750).isGreaterThanOrEqualTo(2000);
        assertThat(h.outcome(id)).isEqualTo(new Outcome.Abandoned());
        assertThat(h.queues.abandonedWorkers()).contains(QueueHarness.room("lounge"));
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
        assertThat(both.await(20, TimeUnit.SECONDS)).isTrue();

        long millis = elapsedMillis(() -> h.queues.shutdown(Duration.ofMillis(100)));

        assertThat(millis).isGreaterThanOrEqualTo(2000).isLessThan(100 + 2000 + 750);
        assertThat(h.queues.abandonedWorkers()).containsExactlyInAnyOrder(QueueHarness.room("lounge"),
            QueueHarness.room("kitchen"));
    }

    @Test
    void aHeadStillQueuedWhenTheQueueIsAbortedIsDroppedAndNeverRun() {
        CommandId id = h.enqueue("lounge", TestSpecs.favourite());

        h.queues.queueFor(QueueHarness.room("lounge")).orElseThrow().abort();

        assertThat(h.runNext("lounge")).isFalse();
        assertThat(h.outcome(id)).isEqualTo(new Outcome.DroppedStale());
        assertThat(h.seen).isEmpty();
    }

    @Test
    void aHeadAlreadyTakenWhenTheQueueIsAbortedRunsButIsRecordedAbandonedAndItsResultIsIgnored() {
        h.behaviour = (command, context) -> {
            h.queues.queueFor(QueueHarness.room("lounge")).orElseThrow().abort();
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

    private long[] drainWithTimeSource(long... readings) throws InterruptedException {
        QueueHarness round = new QueueHarness();
        AtomicInteger calls = new AtomicInteger();
        QueueDependencies deps = new QueueDependencies(round.store, round.clock, round.scheduler,
            (command, context) -> {
                started.countDown();
                new CountDownLatch(1).await();
                return new Outcome.Succeeded(false, null);
            }, round.projection, (resource, cached) -> false, round.liveness, Thread.ofVirtual().factory(),
            () -> new UUID(3, 3));
        CommandQueues queues = new CommandQueues(deps, QueueConfig.DEFAULT, () -> {
            int call = calls.getAndIncrement();
            return call < readings.length ? readings[call] : 100_000_000_000L;
        });
        queues.register(QueueHarness.room("lounge"));
        queues.enqueue(QueueHarness.room("lounge"), TestSpecs.on(), "c");
        queues.start();
        assertThat(started.await(20, TimeUnit.SECONDS)).isTrue();

        queues.shutdown(CommandQueues.DEFAULT_DRAIN);

        Thread worker = queues.queueFor(QueueHarness.room("lounge")).orElseThrow().workerThread();
        await().atMost(PATIENCE).until(() -> !worker.isAlive());
        return new long[] {calls.get()};
    }

    @Test
    void theEightSecondDrainEndsExactlyWhenTheTimeSourceReachesIt() throws InterruptedException {
        long[] justUnder = drainWithTimeSource(0, 7_999_999_999L, 8_000_000_000L);

        assertThat(justUnder[0]).isEqualTo(5);
    }

    @Test
    void theDrainDoesNotWaitOnceTheTimeSourceShowsTheDeadlineHasPassed() throws InterruptedException {
        long[] exactly = drainWithTimeSource(0, 8_000_000_000L);

        assertThat(exactly[0]).isEqualTo(4);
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
    void anInterruptedCallerStopsDrainingAtOnceAndKeepsItsInterruptFlag() {
        CommandId id = h.enqueue("lounge", TestSpecs.on());

        Thread.currentThread().interrupt();
        long millis = elapsedMillis(() -> h.queues.shutdown(Duration.ofSeconds(30)));

        assertThat(Thread.interrupted()).isTrue();
        assertThat(millis).isLessThan(5000);
        assertThat(h.outcome(id)).isEqualTo(new Outcome.DroppedStale());
    }

    @Test
    void anInterruptedCallerStillWaitsOutTheJoinBudgetForAStuckWorkerAndKeepsItsInterruptFlag()
            throws InterruptedException {
        h.behaviour = this::stuck;
        h.enqueue("lounge", TestSpecs.on());
        h.queues.start();
        assertThat(started.await(20, TimeUnit.SECONDS)).isTrue();

        Thread.currentThread().interrupt();
        long millis = elapsedMillis(() -> h.queues.shutdown(Duration.ofMillis(100)));

        assertThat(Thread.interrupted()).isTrue();
        assertThat(millis).as("the join was not cut short by the interrupt")
            .isGreaterThanOrEqualTo(CommandQueues.JOIN_BUDGET.toMillis() - 100).isLessThan(5000);
        assertThat(h.queues.abandonedWorkers()).contains(QueueHarness.room("lounge"));
        assertThat(logs.list).anySatisfy(event -> assertThat(event.getFormattedMessage())
            .startsWith("The worker for hue:rooms/lounge did not stop"));
    }

    @Test
    void anInterruptDuringTheJoinDoesNotEndItEarlyAndIsPutBack() throws InterruptedException {
        h.behaviour = this::stuck;
        h.enqueue("lounge", TestSpecs.on());
        h.queues.start();
        assertThat(started.await(20, TimeUnit.SECONDS)).isTrue();
        long[] took = new long[1];
        boolean[] flagKept = new boolean[1];
        Thread caller = new Thread(() -> {
            took[0] = elapsedMillis(() -> h.queues.shutdown(Duration.ZERO));
            flagKept[0] = Thread.currentThread().isInterrupted();
        });
        caller.start();
        await().atMost(Duration.ofSeconds(20)).until(() -> caller.getState() == Thread.State.TIMED_WAITING);

        caller.interrupt();
        caller.join(20_000);

        assertThat(caller.isAlive()).isFalse();
        assertThat(flagKept[0]).isTrue();
        assertThat(took[0]).as("the join carried on to the end of its budget")
            .isGreaterThanOrEqualTo(CommandQueues.JOIN_BUDGET.toMillis() - 100);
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
        assertThat(started.await(20, TimeUnit.SECONDS)).isTrue();

        long millis = elapsedMillis(() -> h.queues.shutdown(Duration.ofMillis(400)));

        assertThat(millis).isGreaterThanOrEqualTo(400).isLessThan(400 + 600);
    }
}
