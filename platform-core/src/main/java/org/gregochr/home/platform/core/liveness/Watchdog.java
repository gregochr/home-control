package org.gregochr.home.platform.core.liveness;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Halts a wedged process so the container restarts. Every {@value #PERIOD_SECONDS} seconds it evaluates the
 * {@link LivenessRegistry}; a check that has failed continuously for {@value #LIMIT_SECONDS} seconds is logged at
 * ERROR with its reason, and then the process is halted through the {@link Halter}.
 */
public final class Watchdog {

    /** How often the registry is evaluated, in seconds. */
    public static final long PERIOD_SECONDS = 5;

    /** How long a check must fail continuously before the process is halted, in seconds. */
    public static final long LIMIT_SECONDS = 60;

    /** The exit status passed to the {@link Halter}. */
    public static final int HALT_STATUS = 1;

    private static final Logger LOG = LoggerFactory.getLogger(Watchdog.class);
    private static final Duration PERIOD = Duration.ofSeconds(PERIOD_SECONDS);
    private static final Duration LIMIT = Duration.ofSeconds(LIMIT_SECONDS);

    private final LivenessRegistry registry;
    private final Clock clock;
    private final Scheduler scheduler;
    private final Halter halter;
    private final Map<String, Instant> failingSince = new HashMap<>();

    /**
     * Creates a watchdog. It does nothing until {@link #start()}.
     *
     * @param registry the checks to evaluate
     * @param clock the time source
     * @param scheduler runs the periodic evaluation
     * @param halter stops the process
     */
    public Watchdog(LivenessRegistry registry, Clock clock, Scheduler scheduler, Halter halter) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.halter = Objects.requireNonNull(halter, "halter");
    }

    /**
     * Starts evaluating every {@value #PERIOD_SECONDS} seconds, the first time after one period.
     *
     * @return a handle that stops the watchdog
     */
    public ScheduledHandle start() {
        return scheduler.scheduleAtFixedRate(this::evaluate, PERIOD, PERIOD);
    }

    private synchronized void evaluate() {
        Instant now = clock.instant();
        for (Map.Entry<String, Liveness> check : registry.evaluate().checks().entrySet()) {
            String name = check.getKey();
            Liveness result = check.getValue();
            if (result.healthy()) {
                failingSince.remove(name);
                continue;
            }
            Duration failing = Duration.between(failingSince.computeIfAbsent(name, key -> now), now);
            if (failing.compareTo(LIMIT) >= 0) {
                LOG.error("Liveness check '{}' has failed for {} s: {}. Halting the process.",
                    name, failing.toSeconds(), result.reason());
                halter.halt(HALT_STATUS);
            }
        }
    }
}
