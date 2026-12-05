package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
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
    void whatIsStillQueuedAtTheDrainDeadlineIsDroppedAndSoIsTheRunningCommand() throws InterruptedException {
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
        for (CommandId id : List.of(running, queued, other)) {
            assertThat(h.outcome(id)).isEqualTo(new Outcome.DroppedStale());
        }
        assertThat(h.state("lounge").pendingCommandId()).isNull();
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(h.queues.queueFor(QueueHarness.room("lounge"))
            .orElseThrow().workerThread().isAlive()).isFalse());
        assertThat(h.outcome(running)).isEqualTo(new Outcome.DroppedStale());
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
        assertThat(h.outcome(id)).isEqualTo(new Outcome.DroppedStale());
        assertThat(h.queues.abandonedWorkers()).containsExactly(QueueHarness.room("lounge"));
        assertThat(logs.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("hue:rooms/lounge").contains("abandoned");
        });

        release.set(true);
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(h.queues.queueFor(QueueHarness.room("lounge"))
            .orElseThrow().workerThread().isAlive()).isFalse());
        assertThat(h.outcome(id)).isEqualTo(new Outcome.DroppedStale());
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
    void aHeadTakenAtTheDeadlineIsRunOrDroppedNeverBoth() {
        List<CommandId> ids = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            QueueHarness round = new QueueHarness("lounge");
            CommandId id = round.enqueue("lounge", TestSpecs.favourite());
            round.queues.start();
            round.queues.shutdown(Duration.ZERO);
            Outcome outcome = round.outcome(id);
            boolean ran = !round.seen.isEmpty();
            if (!ran) {
                assertThat(outcome).isEqualTo(new Outcome.DroppedStale());
            } else {
                assertThat(outcome).isIn(new Outcome.DroppedStale(), new Outcome.Succeeded(false, null));
            }
            assertThat(round.seen.size()).isLessThanOrEqualTo(1);
            ids.add(id);
        }
        assertThat(ids).hasSize(20);
    }

    /** A spec whose name cannot be read once the test says so, so that shutdown's own bookkeeping fails. */
    private static final class ExplodingSpec implements CommandSpec {
        private final CommandSpec real = TestSpecs.plain("real");
        private final AtomicBoolean boom;

        ExplodingSpec(AtomicBoolean boom) {
            this.boom = boom;
        }

        @Override
        public String name() {
            if (boom.get()) {
                throw new IllegalStateException("hook failed");
            }
            return real.name();
        }

        @Override
        public java.util.Optional<CommandFamily> family() {
            return real.family();
        }

        @Override
        public java.util.Set<CommandFamily> dependsOn() {
            return real.dependsOn();
        }

        @Override
        public boolean readsAtRunTime() {
            return real.readsAtRunTime();
        }

        @Override
        public java.util.Optional<Duration> staleAfter() {
            return real.staleAfter();
        }

        @Override
        public boolean covers(CommandSpec earlier) {
            return real.covers(earlier);
        }

        @Override
        public java.util.Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
            return real.combineWith(earlierAdjacent);
        }

        @Override
        public Object desired(Object before) {
            return real.desired(before);
        }
    }

    @Test
    void shutdownNeverThrowsEvenWhenAHookDoes() {
        AtomicBoolean boom = new AtomicBoolean();
        h.enqueue("lounge", new ExplodingSpec(boom));
        boom.set(true);

        assertThatCode(() -> h.queues.shutdown(Duration.ZERO)).doesNotThrowAnyException();

        assertThat(logs.list).anySatisfy(event -> assertThat(event.getFormattedMessage())
            .isEqualTo("Queue shutdown failed"));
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
    void anInterruptedCallerStopsJoiningAtOnceAndLogsTheStuckWorker() throws InterruptedException {
        h.behaviour = this::stuck;
        h.enqueue("lounge", TestSpecs.on());
        h.queues.start();
        assertThat(started.await(20, TimeUnit.SECONDS)).isTrue();

        Thread.currentThread().interrupt();
        long millis = elapsedMillis(() -> h.queues.shutdown(Duration.ofMillis(100)));

        assertThat(Thread.interrupted()).isTrue();
        assertThat(millis).isLessThan(1500);
        assertThat(h.queues.abandonedWorkers()).containsExactly(QueueHarness.room("lounge"));
        assertThat(logs.list).anySatisfy(event -> assertThat(event.getFormattedMessage())
            .isEqualTo("Interrupted while joining the workers"));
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
