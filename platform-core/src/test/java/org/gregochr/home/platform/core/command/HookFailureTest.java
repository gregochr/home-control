package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.junit.jupiter.api.Test;

/** A failing service hook or scheduler fails one command at most: the worker survives and every command ends. */
class HookFailureTest {

    private final QueueHarness h = new QueueHarness("lounge");
    private final ResourceId lounge = QueueHarness.room("lounge");

    private static FakeCommandSpec npeOnUnknown() {
        return FakeCommandSpec.named("npe").family(TestSpecs.LIGHTING).desired(before -> before.toString()).build();
    }

    private static Outcome.Failed internalFailure() {
        return new Outcome.Failed(Problems.internal());
    }

    private CommandQueues queuesWith(Scheduler scheduler) {
        QueueDependencies deps = new QueueDependencies(h.store, h.clock, scheduler,
            (command, context) -> new Outcome.Succeeded(false, null), h.projection, (resource, cached) -> false,
            new LivenessRegistry(), Thread.ofVirtual().factory(), () -> new UUID(8, h.ids.incrementAndGet()));
        CommandQueues queues = new CommandQueues(deps);
        queues.register(lounge);
        return queues;
    }

    /** A scheduler that cannot schedule. */
    private static final class BrokenScheduler implements Scheduler {
        @Override
        public ScheduledHandle schedule(Runnable task, Duration delay) {
            throw new IllegalStateException("scheduler is shut down");
        }

        @Override
        public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    void aDesiredThatThrowsOnAnUnknownBeforeFailsThatCommandAndTheNextOneRuns() {
        CommandId bad = h.enqueue("lounge", npeOnUnknown());
        CommandId good = h.enqueue("lounge", TestSpecs.group());

        assertThat(h.runNext("lounge")).isTrue();
        assertThat(h.runNext("lounge")).isTrue();

        assertThat(h.outcome(bad)).isEqualTo(internalFailure());
        assertThat(h.outcome(good)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(h.state("lounge").pendingCommandId()).isNull();
        assertThat(h.seen).extracting(QueueHarness.Seen::command).containsExactly("group");
    }

    @Test
    void theRealWorkerSurvivesAHookThatThrowsWhileStartingACommand() {
        h.queues.start();
        CommandId bad = h.enqueue("lounge", npeOnUnknown());
        CommandId good = h.enqueue("lounge", TestSpecs.group());

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(h.queues.status(good).orElseThrow().phase())
            .isEqualTo(CommandStatus.Phase.FINAL));

        assertThat(h.outcome(bad)).isEqualTo(internalFailure());
        h.queues.shutdown(Duration.ofSeconds(1));
    }

    @Test
    void aStaleCheckThatThrowsFailsThatCommandToo() {
        FakeCommandSpec brokenStale = FakeCommandSpec.named("broken").build();
        CommandSpec throwing = new ExplodingStaleSpec(brokenStale);
        CommandId id = h.enqueue("lounge", throwing);

        h.runNext("lounge");

        assertThat(h.outcome(id)).isEqualTo(internalFailure());
    }

    @Test
    void aSchedulerThatThrowsWhileSettlingStillRecordsTheOutcomeAndTheWorkerSurvives() {
        CommandQueues queues = queuesWith(new BrokenScheduler());
        queues.start();

        CommandId first = queues.enqueue(lounge, TestSpecs.on(), "c");
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(queues.status(first).orElseThrow().phase())
            .isEqualTo(CommandStatus.Phase.FINAL));
        CommandId second = queues.enqueue(lounge, TestSpecs.off(), "c");
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(queues.status(second).orElseThrow().phase())
            .isEqualTo(CommandStatus.Phase.FINAL));

        assertThat(queues.status(first).orElseThrow().outcome()).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(queues.status(second).orElseThrow().outcome()).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(h.state("lounge").pendingCommandId()).isNull();
        queues.shutdown(Duration.ofSeconds(1));
    }

    @Test
    void aFailingRecomputeOfDesiredAtEnqueueStillQueuesTheCommandAndWakesTheWorker() {
        AtomicBoolean boom = new AtomicBoolean();
        FakeCommandSpec flaky = FakeCommandSpec.named("flaky").family(TestSpecs.LIGHTING).desired(before -> {
            if (boom.get()) {
                throw new IllegalStateException("hook failed");
            }
            return "on";
        }).build();
        h.queues.start();
        boom.set(true);

        CommandId id = h.enqueue("lounge", flaky);

        CompletableFuture<CommandStatus> done = h.queues.outcomes().await(id, Duration.ofSeconds(15));
        assertThat(done.orTimeout(PATIENCE.toSeconds(), TimeUnit.SECONDS).join().outcome())
            .isEqualTo(internalFailure());
        h.queues.shutdown(Duration.ofSeconds(1));
    }

    /** A spec whose staleness limit cannot be read. */
    private static final class ExplodingStaleSpec implements CommandSpec {
        private final CommandSpec real;

        ExplodingStaleSpec(CommandSpec real) {
            this.real = real;
        }

        @Override
        public String name() {
            return real.name();
        }

        @Override
        public Optional<CommandFamily> family() {
            return real.family();
        }

        @Override
        public Set<CommandFamily> dependsOn() {
            return real.dependsOn();
        }

        @Override
        public boolean readsAtRunTime() {
            return real.readsAtRunTime();
        }

        @Override
        public Optional<Duration> staleAfter() {
            throw new IllegalStateException("hook failed");
        }

        @Override
        public boolean covers(CommandSpec earlier) {
            return real.covers(earlier);
        }

        @Override
        public Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
            return real.combineWith(earlierAdjacent);
        }

        @Override
        public Object desired(Object before) {
            return real.desired(before);
        }
    }
}
