package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.junit.jupiter.api.Test;

class ResourceQueueEdgeTest {

    private final QueueHarness h = new QueueHarness("lounge");

    private ResourceQueue queue() {
        return h.queues.queueFor(QueueHarness.room("lounge")).orElseThrow();
    }

    /** Remembers every task and runs them on demand, even ones the queue has cancelled. */
    private static final class CapturingScheduler implements Scheduler {
        private final List<Runnable> tasks = new ArrayList<>();

        @Override
        public ScheduledHandle schedule(Runnable task, Duration delay) {
            tasks.add(task);
            return () -> { };
        }

        @Override
        public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    void anIdleWorkerThatIsInterruptedWithoutShutdownKeepsServing() {
        h.queues.start();
        Thread worker = queue().workerThread();
        await().atMost(PATIENCE).until(() -> worker.getState() == Thread.State.WAITING);
        queue().interruptWorker();

        CommandId id = h.enqueue("lounge", TestSpecs.on());

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(h.queues.status(id).orElseThrow().phase())
            .isEqualTo(CommandStatus.Phase.FINAL));
        assertThat(queue().workerAlive()).isTrue();
        h.queues.shutdown(Duration.ofSeconds(1));
    }

    @Test
    void theWorkerStartsOnlyOnce() {
        h.queues.start();

        assertThatIllegalStateException().isThrownBy(() -> queue().start(new Thread(() -> { })))
            .withMessageContaining("already started");
        h.queues.shutdown(Duration.ofSeconds(1));
    }

    @Test
    void anAbortedQueueRefusesCommandsAndRunsNothing() {
        QueueAborts.abort(h, "lounge");

        ResourceQueue aborted = queue();
        QueuedCommand late = new QueuedCommand(TestSpecs.on(), new CommandId(new UUID(7, 7)),
            QueueHarness.room("lounge"), h.clock.instant(), "c");
        assertThatThrownBy(() -> aborted.enqueue(late, numbered -> { })).isInstanceOfSatisfying(
            CommandRejectedException.class, e -> assertThat(e.problem().type()).isEqualTo(ProblemType.SHUTTING_DOWN));
        assertThat(queue().runNext()).isFalse();
        assertThat(queue().isClosed()).isTrue();
    }

    @Test
    void statusOfAQueuedCommandIsQueuedWhileAnotherRuns() {
        AtomicReference<CommandStatus> waiting = new AtomicReference<>();
        CommandId[] queued = new CommandId[1];
        h.behaviour = (command, context) -> {
            waiting.set(h.queues.status(queued[0]).orElseThrow());
            return new Outcome.Succeeded(false, null);
        };
        h.enqueue("lounge", TestSpecs.on());
        queued[0] = h.enqueue("lounge", TestSpecs.group());

        h.runNext("lounge");

        assertThat(waiting.get().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
    }

    @Test
    void anOpenWorkerThatIsAliveIsHealthy() {
        h.queues.start();

        assertThat(queue().workerAlive()).isTrue();
        assertThat(h.liveness.evaluate().healthy()).isTrue();
        h.queues.shutdown(Duration.ofSeconds(1));
    }

    @Test
    void aSettleTimeoutFiringForAReplacedValueChangesNothing() {
        CapturingScheduler capturing = new CapturingScheduler();
        QueueDependencies deps = new QueueDependencies(h.store, h.clock, capturing,
            (command, context) -> new Outcome.Succeeded(false, null), h.projection, (resource, cached) -> false,
            new LivenessRegistry(), Thread.ofVirtual().factory(), () -> new UUID(9, h.ids.incrementAndGet()));
        CommandQueues queues = new CommandQueues(deps);
        queues.register(QueueHarness.room("lounge"));
        ResourceQueue only = queues.queueFor(QueueHarness.room("lounge")).orElseThrow();
        queues.enqueue(QueueHarness.room("lounge"), TestSpecs.on(), "c");
        only.runNext();
        queues.enqueue(QueueHarness.room("lounge"), TestSpecs.off(), "c");
        only.runNext();
        assertThat(capturing.tasks).hasSize(2);
        long seq = h.store.seq();

        capturing.tasks.getFirst().run();

        assertThat(h.store.seq()).isEqualTo(seq);
        assertThat(h.desired("lounge", "lighting")).isEqualTo("off");
        capturing.tasks.getLast().run();
        assertThat(h.state("lounge").desired()).isNull();
    }
}
