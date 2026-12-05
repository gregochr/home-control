package org.gregochr.home.platform.core.command;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;

/**
 * The computed liveness checks of one queue: the worker thread is alive, the running command has run for less than
 * {@code max-run} + 30 s, and, with nothing running, the head has waited for less than that. A failing check
 * reaches the watchdog only after 60 s more, so a halt needs a genuinely wedged queue.
 */
final class QueueLiveness {

    private QueueLiveness() {
    }

    static void register(LivenessRegistry registry, ResourceQueue queue, Clock clock, QueueConfig config) {
        String base = "queue " + queue.id().identity();
        Duration limit = config.livenessLimit();
        registry.register(base + " worker",
            () -> queue.workerAlive() ? Liveness.OK : Liveness.failing("the worker thread is dead"));
        registry.register(base + " running",
            () -> check(queue.runningSince(), clock, limit, "a command has been running for "));
        registry.register(base + " head",
            () -> check(queue.headWaitingSince(), clock, limit, "the head command has waited for "));
    }

    private static Liveness check(Optional<Instant> since, Clock clock, Duration limit, String what) {
        if (since.isEmpty()) {
            return Liveness.OK;
        }
        Duration age = Duration.between(since.get(), clock.instant());
        return age.compareTo(limit) < 0 ? Liveness.OK : Liveness.failing(what + age.toSeconds() + " s");
    }
}
