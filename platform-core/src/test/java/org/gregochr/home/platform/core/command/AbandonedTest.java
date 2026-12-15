package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.Bounded;
import org.junit.jupiter.api.Test;

/** A command running at the shutdown deadline may have been applied, so it is abandoned, not dropped. */
class AbandonedTest {

    private final QueueHarness h = new QueueHarness("lounge");
    private final CountDownLatch started = new CountDownLatch(1);

    @Test
    void awaitOnACommandRunningAtTheDeadlineCompletesWithAbandonedAndItsTimes() throws InterruptedException {
        h.behaviour = (command, context) -> {
            started.countDown();
            new CountDownLatch(1).await();
            return new Outcome.Succeeded(false, null);
        };
        CommandId running = h.enqueue("lounge", TestSpecs.on());
        CommandId queued = h.enqueue("lounge", TestSpecs.group());
        h.queues.start();
        assertThat(started.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        Instant startedAt = h.clock.instant();
        h.clock.advance(Duration.ofSeconds(3));
        CompletableFuture<CommandStatus> future = h.queues.outcomes().await(running, Duration.ofSeconds(30));
        CompletableFuture<CommandStatus> waitingForQueued = h.queues.outcomes().await(queued, Duration.ofSeconds(30));
        assertThat(future).isNotDone();

        h.queues.shutdown(Duration.ofMillis(100));

        assertThat(future).isCompleted();
        assertThat(Bounded.result(future)).isEqualTo(new CommandStatus(running, "on", CommandStatus.Phase.FINAL,
            new Outcome.Abandoned(), "test-client", startedAt, startedAt, startedAt.plusSeconds(3)));
        assertThat(Bounded.result(waitingForQueued).outcome()).isEqualTo(new Outcome.DroppedStale());
    }

    @Test
    void aLateResultAfterAbandonmentChangesNothing() {
        h.behaviour = (command, context) -> {
            QueueAborts.abort(h, "lounge");
            return new Outcome.Failed(Problems.internal());
        };
        CommandId id = h.enqueue("lounge", TestSpecs.on());

        h.runNext("lounge");

        assertThat(h.outcome(id)).isEqualTo(new Outcome.Abandoned());
        assertThat(h.state("lounge").desired()).isNull();
    }
}
