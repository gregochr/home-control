package org.gregochr.home.hue.command;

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
        Instant now = rig.kit.clock().instant();
        QueuedCommand command = new QueuedCommand(spec, new CommandId(UUID.randomUUID()), resource, enqueuedAt,
            HueRig.CLIENT);
        return rig.executor.execute(command, new ExecutionContext(before, target, resource, rig.kit.clock(),
            now.plusSeconds(30)));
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
