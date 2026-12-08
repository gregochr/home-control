package org.gregochr.home.platform.core.liveness;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.ExecutorScheduler;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Ticker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Halts a wedged process so the container restarts. Every {@value #PERIOD_SECONDS} seconds it evaluates the
 * {@link LivenessRegistry}; a check that has failed continuously for {@value #LIMIT_SECONDS} seconds is logged at
 * ERROR with its reason, and then the process is halted through the {@link Halter}.
 *
 * <p>How long a check has failed is measured on a monotonic ticker, never the wall clock, so a step of the clock
 * can neither halt a healthy process nor keep a wedged one alive. The watchdog must not share a thread that
 * anything else can block: {@link #onOwnThread} gives it one of its own, and is what a service should use.
 */
public final class Watchdog {

    /** How often the registry is evaluated, in seconds. */
    public static final long PERIOD_SECONDS = 5;

    /** How long a check must fail continuously before the process is halted, in seconds. */
    public static final long LIMIT_SECONDS = 60;

    /** The exit status passed to the {@link Halter}. */
    public static final int HALT_STATUS = 1;

    /** The name of the thread {@link #onOwnThread} runs on. */
    public static final String THREAD_NAME = "home-watchdog";

    private static final Logger LOG = LoggerFactory.getLogger(Watchdog.class);
    private static final Duration PERIOD = Duration.ofSeconds(PERIOD_SECONDS);
    private static final long LIMIT_NANOS = Duration.ofSeconds(LIMIT_SECONDS).toNanos();

    private final LivenessRegistry registry;
    private final LongSupplier ticker;
    private final Scheduler scheduler;
    private final Halter halter;
    private final ScheduledThreadPoolExecutor ownThread;
    private final Map<String, Long> failingSince = new HashMap<>();

    /**
     * Creates a watchdog that runs on the scheduler it is given, timing failures on the ticker that goes with the
     * clock. It does nothing until {@link #start()}.
     *
     * @param registry the checks to evaluate
     * @param clock the platform's clock, which decides the ticker ({@link Ticker#forClock})
     * @param scheduler runs the periodic evaluation; nothing else should be able to block it
     * @param halter stops the process
     */
    public Watchdog(LivenessRegistry registry, Clock clock, Scheduler scheduler, Halter halter) {
        this(registry, Ticker.forClock(Objects.requireNonNull(clock, "clock")), scheduler, halter, null);
    }

    /**
     * Creates a watchdog that runs on the scheduler it is given, timing failures on a given ticker.
     *
     * @param registry the checks to evaluate
     * @param ticker the monotonic source (nanoseconds) failures are timed on
     * @param scheduler runs the periodic evaluation
     * @param halter stops the process
     * @return a watchdog that does nothing until {@link #start()}
     */
    public static Watchdog withTicker(LivenessRegistry registry, LongSupplier ticker, Scheduler scheduler,
            Halter halter) {
        return new Watchdog(registry, ticker, scheduler, halter, null);
    }

    private Watchdog(LivenessRegistry registry, LongSupplier ticker, Scheduler scheduler, Halter halter,
            ScheduledThreadPoolExecutor ownThread) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.ticker = Objects.requireNonNull(ticker, "ticker");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.halter = Objects.requireNonNull(halter, "halter");
        this.ownThread = ownThread;
    }

    /**
     * Creates a watchdog with a scheduler and a thread of its own (a daemon named {@value #THREAD_NAME}), so a
     * blocked timer thread, an exhausted pool or a wedged queue can never keep it from evaluating. Stopping it
     * (cancelling the handle {@link #start()} returns) ends the thread.
     *
     * @param registry the checks to evaluate
     * @param ticker the monotonic source (nanoseconds) failures are timed on, normally {@link Ticker#system()}
     * @param halter stops the process
     * @return a watchdog that does nothing until {@link #start()}
     */
    public static Watchdog onOwnThread(LivenessRegistry registry, LongSupplier ticker, Halter halter) {
        return onOwnThread(registry, ticker, halter, Thread.ofPlatform().daemon().name(THREAD_NAME).factory());
    }

    /** As {@link #onOwnThread(LivenessRegistry, LongSupplier, Halter)}, with the thread factory a test supplies. */
    static Watchdog onOwnThread(LivenessRegistry registry, LongSupplier ticker, Halter halter,
            ThreadFactory threads) {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, threads);
        executor.setRemoveOnCancelPolicy(true);
        return new Watchdog(registry, ticker, new ExecutorScheduler(executor), halter, executor);
    }

    /**
     * Starts evaluating every {@value #PERIOD_SECONDS} seconds, the first time after one period.
     *
     * @return a handle that stops the watchdog (and, for one made by {@link #onOwnThread}, its thread)
     */
    public ScheduledHandle start() {
        ScheduledHandle handle = scheduler.scheduleAtFixedRate(this::evaluate, PERIOD, PERIOD);
        if (ownThread == null) {
            return handle;
        }
        return () -> {
            handle.cancel();
            ownThread.shutdownNow();
        };
    }

    private synchronized void evaluate() {
        long now = ticker.getAsLong();
        for (Map.Entry<String, Liveness> check : registry.evaluate().checks().entrySet()) {
            String name = check.getKey();
            Liveness result = check.getValue();
            if (result.healthy()) {
                failingSince.remove(name);
                continue;
            }
            long failing = now - failingSince.computeIfAbsent(name, key -> now);
            if (failing >= LIMIT_NANOS) {
                LOG.error("Liveness check '{}' has failed for {} s: {}. Halting the process.",
                    name, Duration.ofNanos(failing).toSeconds(), result.reason());
                halter.halt(HALT_STATUS);
            }
        }
    }
}
