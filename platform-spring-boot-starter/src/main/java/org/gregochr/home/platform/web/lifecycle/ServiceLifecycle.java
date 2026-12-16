package org.gregochr.home.platform.web.lifecycle;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.RampRunner;
import org.gregochr.home.platform.web.endpoint.CommandResponses;
import org.gregochr.home.platform.web.sse.SseSessions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Starts the command workers when the application is up, and on the way down stops everything that would keep
 * graceful shutdown waiting, in this order:
 * <ol>
 *   <li>stop the watchdog, so the shutdown itself can't trip it;
 *   <li>stop the ramp runner, if the service has one, so no point is issued while the queues drain and every ramp
 *       ends as abandoned;
 *   <li>shut the queues down (drain, then drop what is left, then join the workers);
 *   <li>complete every request that is waiting with {@code Prefer: wait}, with its latest status;
 *   <li>complete every event stream and release its subscriber.
 * </ol>
 * The last two steps run in a {@code finally}, so they happen even if step 2 fails or a worker is stuck. Boot's
 * graceful shutdown waits for every open async request, and a stream never ends by itself, so without them the web
 * server would sit out the whole shutdown timeout.
 *
 * <p>It runs in phase {@code Integer.MAX_VALUE}, so it stops 1024 phases before the web server's graceful shutdown
 * ({@code Integer.MAX_VALUE - 1024}), which Tomcat serves requests until. It therefore first stops accepting new
 * event streams, and then completes the requests the web server will wait for.
 */
public final class ServiceLifecycle implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceLifecycle.class);

    /** How long shutdown waits for event streams to finish closing, in total. */
    static final Duration STREAM_BUDGET = Duration.ofSeconds(1);

    private final CommandQueues queues;
    private final CommandResponses responses;
    private final SseSessions sessions;
    private final WatchdogLifecycle watchdog;
    private final Duration drain;
    private final RampRunner ramps;
    private final AtomicBoolean running = new AtomicBoolean();

    /**
     * Creates the lifecycle.
     *
     * @param queues the service's command queues
     * @param responses holds the requests waiting on a command
     * @param sessions holds the open event streams
     * @param watchdog the watchdog, stopped first
     * @param drain how long the queues may drain before they drop what is left
     */
    public ServiceLifecycle(CommandQueues queues, CommandResponses responses, SseSessions sessions,
            WatchdogLifecycle watchdog, Duration drain) {
        this(queues, responses, sessions, watchdog, drain, null);
    }

    /**
     * Creates the lifecycle of a service that has ramps.
     *
     * @param queues the service's command queues
     * @param responses holds the requests waiting on a command
     * @param sessions holds the open event streams
     * @param watchdog the watchdog, stopped first
     * @param drain how long the queues may drain before they drop what is left
     * @param ramps the ramp runner, stopped right after the watchdog, or null if the service has none
     */
    public ServiceLifecycle(CommandQueues queues, CommandResponses responses, SseSessions sessions,
            WatchdogLifecycle watchdog, Duration drain, RampRunner ramps) {
        this.ramps = ramps;
        this.queues = queues;
        this.responses = responses;
        this.sessions = sessions;
        this.watchdog = watchdog;
        this.drain = drain;
    }

    @Override
    public void start() {
        if (running.compareAndSet(false, true)) {
            queues.start();
        }
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        sessions.beginClosing();
        try {
            watchdog.stop();
            stopRamps();
            queues.shutdown(drain);
        } finally {
            try {
                responses.completeAll();
            } finally {
                sessions.closeAll(STREAM_BUDGET);
            }
        }
    }

    /** A runner that fails to stop must not keep the queues from shutting down. */
    private void stopRamps() {
        if (ramps == null) {
            return;
        }
        try {
            ramps.stop();
        } catch (RuntimeException e) {
            LOG.error("The ramp runner could not be stopped; the queues will still shut down", e);
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }
}
