package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * A failing service hook or scheduler must fail one command at most: the worker survives, every command ends with
 * an outcome, and a half-made change is never left behind.
 */
class ResilienceTest {

    private final QueueHarness h = new QueueHarness("lounge", "kitchen");
    private final ResourceId lounge = QueueHarness.room("lounge");
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger queuesLogger = (Logger) LoggerFactory.getLogger(CommandQueues.class);
    private final Logger workerLogger = (Logger) LoggerFactory.getLogger(QueueWorker.class);

    @BeforeEach
    void captureLogs() {
        logs.start();
        queuesLogger.addAppender(logs);
        workerLogger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        queuesLogger.detachAppender(logs);
        workerLogger.detachAppender(logs);
        logs.stop();
    }

    @Test
    void anUnexpectedFailureOutsideTheExecutorDoesNotKillTheWorker() {
        AtomicBoolean boom = new AtomicBoolean();
        h.behaviour = (command, context) -> {
            if (command.spec().name().equals("real")) {
                boom.set(true);
            }
            return new Outcome.Succeeded(false, null);
        };
        h.queues.start();
        h.enqueue("lounge", new ExplodingSpec(boom));
        await().atMost(PATIENCE).until(boom::get);
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(h.state("lounge").pendingCommandId()).isNull());

        boom.set(false);
        CommandId next = h.enqueue("lounge", TestSpecs.group());

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(h.queues.status(next).orElseThrow().phase())
            .isEqualTo(CommandStatus.Phase.FINAL));
        assertThat(h.queues.queueFor(lounge).orElseThrow().workerAlive()).isTrue();
        h.queues.shutdown(Duration.ofSeconds(1));
    }

    @Test
    void aThrowInOneQueuesAbortStillAbortsAndJoinsTheOthers() throws InterruptedException {
        CountDownLatch blocked = new CountDownLatch(2);
        h.behaviour = (command, context) -> {
            blocked.countDown();
            new CountDownLatch(1).await();
            return new Outcome.Succeeded(false, null);
        };
        AtomicBoolean boom = new AtomicBoolean();
        h.enqueue("lounge", TestSpecs.plain("first"));
        h.enqueue("lounge", new ExplodingSpec(boom));
        CommandId kitchen = h.enqueue("kitchen", TestSpecs.plain("kitchen-command"));
        h.queues.start();
        assertThat(blocked.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        boom.set(true);

        h.queues.shutdown(Duration.ofMillis(100));

        assertThat(h.outcome(kitchen)).isEqualTo(new Outcome.Abandoned());
        assertThat(h.queues.queueFor(QueueHarness.room("kitchen")).orElseThrow().workerThread().isAlive()).isFalse();
        assertThat(h.queues.queueFor(QueueHarness.room("kitchen")).orElseThrow().isClosed()).isTrue();
        assertThat(logs.list).anySatisfy(event -> assertThat(event.getFormattedMessage())
            .isEqualTo("Queue shutdown failed: could not abort hue:rooms/lounge"));
    }

    // Minor findings

    @Test
    void aCancelOutThatEmptiesTheQueueLetsADrainFinishAtOnce() throws Exception {
        h.enqueue("lounge", TestSpecs.toggle());
        ResourceQueue queue = h.queues.queueFor(lounge).orElseThrow();
        CompletableFuture<Boolean> idle = CompletableFuture.supplyAsync(() -> {
            try {
                return queue.awaitIdle(Duration.ofSeconds(30).toNanos());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        });
        assertThat(idle.isDone()).isFalse();

        h.enqueue("lounge", TestSpecs.toggle());

        assertThat(idle.get(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void anInterruptFlagLeftByAnExecutorDoesNotFailTheNextCommand() {
        AtomicBoolean sawInterrupt = new AtomicBoolean();
        AtomicInteger calls = new AtomicInteger();
        h.behaviour = (command, context) -> {
            if (calls.incrementAndGet() == 1) {
                Thread.currentThread().interrupt();
            } else {
                sawInterrupt.set(Thread.currentThread().isInterrupted());
            }
            return new Outcome.Succeeded(false, null);
        };
        h.enqueue("lounge", TestSpecs.on());
        CommandId second = h.enqueue("lounge", TestSpecs.group());

        h.runNext("lounge");
        h.runNext("lounge");

        assertThat(sawInterrupt).isFalse();
        assertThat(h.outcome(second)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }

    @Test
    void aMergedSpecThatBreaksTheInvariantsRejectsTheNewCommandAndLeavesTheQueueAlone() {
        FakeCommandSpec bad = FakeCommandSpec.named("bad-merge").family(TestSpecs.LIGHTING).readsAtRunTime().build();
        FakeCommandSpec merging = FakeCommandSpec.named("merging").family(TestSpecs.LIGHTING)
            .combine(earlier -> java.util.Optional.of(new Combination.Merged(bad))).build();
        CommandId first = h.enqueue("lounge", TestSpecs.on());
        long seq = h.store.seq();

        assertThatIllegalStateException().isThrownBy(() -> h.enqueue("lounge", merging))
            .withMessageContaining("depend on its own family");

        assertThat(h.store.seq()).isEqualTo(seq);
        assertThat(h.queues.status(first).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
        assertThat(h.state("lounge").pendingCommandId()).isEqualTo(first.toString());
        assertThat(h.queues.status(new CommandId(new UUID(0, 2)))).isEmpty();
    }

    @Test
    void aRejectionForAFullQueueIsStillTheRightProblem() {
        for (int i = 0; i < 16; i++) {
            h.enqueue("lounge", TestSpecs.plain("p" + i));
        }

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> h.enqueue("lounge", TestSpecs.plain("x")))
            .isInstanceOfSatisfying(org.gregochr.home.platform.core.problem.CommandRejectedException.class,
                e -> assertThat(e.problem().type()).isEqualTo(ProblemType.QUEUE_FULL));
    }

    @Test
    void anInterruptedExecutorRestoresTheFlagAndFailsTheCommandInternally() {
        QueuedCommand command = new QueuedCommand(TestSpecs.plain("interrupted"), new CommandId(new UUID(5, 5)),
            lounge, java.time.Instant.EPOCH, "c");
        Outcome.Executed result = GuardedExecution.run((queued, context) -> {
            throw new InterruptedException("stop");
        }, command, null);
        boolean flagAfter = Thread.interrupted();

        assertThat(flagAfter).isTrue();
        assertThat(result).isInstanceOf(Outcome.Failed.class);
    }

    @Test
    void aStrayInterruptOnAnIdleOpenWorkerIsClearedOnceAndTheNextCommandStillRuns() {
        h.queues.start();
        Thread worker = h.queues.queueFor(lounge).orElseThrow().workerThread();
        await().atMost(PATIENCE).until(() -> worker.getState() == Thread.State.WAITING);

        h.queues.queueFor(lounge).orElseThrow().interruptWorker();

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(logs.list).anySatisfy(event ->
            assertThat(event.getFormattedMessage()).contains("cleared a stray interrupt")));
        await().atMost(PATIENCE).until(() -> worker.getState() == Thread.State.WAITING);
        CommandId id = h.enqueue("lounge", TestSpecs.group());
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(h.queues.status(id).orElseThrow().phase())
            .isEqualTo(CommandStatus.Phase.FINAL));
        assertThat(logs.list).filteredOn(event -> event.getFormattedMessage().contains("stray interrupt"))
            .hasSize(1);
        assertThat(worker.isAlive()).isTrue();
        h.queues.shutdown(Duration.ofSeconds(1));
    }
}
