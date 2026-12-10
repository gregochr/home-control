package org.gregochr.home.hue.command;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.testing.TestLedgers;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Ticker;

/** Runs a command straight through the rig's executor, on the calling thread or on a thread of its own. */
final class DirectRuns {

    private DirectRuns() {
    }

    /** Runs a command as the queue's worker would, with a 30 s deadline on manual time. */
    static Outcome.Executed run(HueRig rig, ResourceId resource, HueSpec spec, Object before, Object target)
            throws InterruptedException {
        return runEnqueued(rig, resource, spec, rig.kit.clock().instant(), before, target);
    }

    /** Runs a command that was accepted at {@code enqueuedAt}, which may be well before it starts. */
    static Outcome.Executed runEnqueued(HueRig rig, ResourceId resource, HueSpec spec, Instant enqueuedAt,
            Object before, Object target) throws InterruptedException {
        ManualClock clock = rig.kit.clock();
        long enqueuedTick = clock.ticker().getAsLong() - Ticker.nanos(Duration.between(enqueuedAt, clock.instant()));
        return runEnqueuedAtTick(rig, resource, spec, enqueuedAt, enqueuedTick, before, target);
    }

    /**
     * Runs a command that the queue accepted at a reading of the rig's ticker, which may be well before it starts.
     * The wall-clock acceptance time is for display only, so a test that steps the wall clock may pass any.
     */
    static Outcome.Executed runEnqueuedAtTick(HueRig rig, ResourceId resource, HueSpec spec, Instant enqueuedAt,
            long enqueuedTick, Object before, Object target) throws InterruptedException {
        ManualClock clock = rig.kit.clock();
        QueuedCommand command = new QueuedCommand(spec, new CommandId(UUID.randomUUID()), resource, enqueuedAt,
            HueRig.CLIENT, 0L, enqueuedTick);
        return rig.executor.execute(command, ExecutionContext.of(before, target, resource, clock,
            clock.ticker(), Duration.ofSeconds(30), TestLedgers.over(rig.queues)));
    }

    static <T> Future<T> async(Callable<T> call) {
        CompletableFuture<T> future = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            try {
                future.complete(call.call());
            } catch (Exception | AssertionError e) {
                future.completeExceptionally(e);
            }
        });
        return future;
    }
}
