package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.OptionalLong;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * The computed liveness checks of one queue: the worker thread is alive, the running command has run for less than
 * {@code max-run} + 30 s, with nothing running the head has waited for less than that, and nobody has held the queue
 * lock for that long. A failing check reaches the watchdog only after 60 s more, so a halt needs a genuinely wedged
 * queue.
 *
 * <p>The checks read volatile state the queue publishes and never take its lock, so a lock that is held for ever
 * is reported by the check for the lock instead of freezing the evaluation. Ages are measured on the monotonic
 * ticker, so a step of the wall clock neither fails a healthy queue nor hides a wedged one.
 */
final class QueueLiveness {

    private QueueLiveness() {
    }

    static void register(LivenessRegistry registry, ResourceQueue queue, LongSupplier ticker, QueueConfig config) {
        String base = "queue " + queue.id().identity();
        long limit = Ticker.nanos(config.livenessLimit());
        registry.register(base + " worker",
            () -> queue.workerAlive() ? Liveness.OK : Liveness.failing("the worker thread is dead"));
        registry.register(base + " running",
            () -> check(queue.runningSince(), ticker, limit, "a command has been running for "));
        registry.register(base + " head",
            () -> check(queue.headWaitingSince(), ticker, limit, "the head command has waited for "));
        registry.register(base + " lock",
            () -> check(queue.lockHeldSince(), ticker, limit, "the queue lock has been held for "));
    }

    private static Liveness check(OptionalLong since, LongSupplier ticker, long limit, String what) {
        if (since.isEmpty()) {
            return Liveness.OK;
        }
        long age = ticker.getAsLong() - since.getAsLong();
        return age < limit ? Liveness.OK : Liveness.failing(what + Duration.ofNanos(age).toSeconds() + " s");
    }
}
