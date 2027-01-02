package org.gregochr.home.hue.bridge;

import java.time.Duration;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.time.Backoff;
import org.gregochr.home.platform.core.time.Deadline;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps the cache in step with the bridge (PLAN 6.3). One platform thread named {@code hue-events} (it blocks on
 * I/O for hours, so it is not a pooled virtual thread) runs one {@link StreamSession} after another: each opens
 * the event stream, resyncs, and follows it. When a connection ends it reconnects after a jittered backoff from
 * 1 s doubling to 60 s, reset once a connection has stayed caught up for 60 s; a forced reconnect (a hard failure
 * from any source) starts the next connection at once.
 *
 * <p>The loop registers a liveness check that fails when it has made no progress for the limit: it records
 * progress whenever it starts a connection, waits for data or waits for a retry. A stopped loop is never
 * unhealthy. Nothing here logs an id, a name or an event.
 *
 * <p>Progress, the backoff and the stay-caught-up measure are all on the monotonic ticker, so a step of the wall
 * clock changes none of them.
 */
public final class EventStreamLoop implements AutoCloseable {

    /** The liveness check's name. */
    static final String LIVENESS_NAME = "hue-events";

    private static final Logger LOG = LoggerFactory.getLogger(EventStreamLoop.class);

    private final BridgeClient client;
    private final BridgeCache cache;
    private final BridgeHealth health;
    private final StreamSettings settings;
    private final MonitorEnvironment environment;
    private final StreamControl control;
    private final Backoff backoff;
    private volatile StreamSession session;
    private Thread thread;
    private int attempt;

    /**
     * Creates the loop and registers its liveness check. It does not run until {@link #start()}.
     *
     * @param client the bridge client, whose stream client and limiter it uses
     * @param cache the cache it keeps
     * @param health the status component it feeds and that can force it to reconnect
     * @param settings its sizes and durations
     * @param environment the ticker, waiter, jitter source and liveness registry
     */
    public EventStreamLoop(BridgeClient client, BridgeCache cache, BridgeHealth health, StreamSettings settings,
            MonitorEnvironment environment) {
        this.client = client;
        this.cache = cache;
        this.health = health;
        this.settings = settings;
        this.environment = environment;
        this.control = new StreamControl(environment.ticker(), environment.waiter());
        this.backoff = new Backoff(settings.backoffInitial(), settings.backoffMax(), environment.random());
        health.onForcedReconnect(control::force);
        environment.liveness().register(LIVENESS_NAME, this::liveness);
    }

    /** Starts the {@code hue-events} thread. */
    public synchronized void start() {
        if (thread != null) {
            throw new IllegalStateException("The event stream loop was already started");
        }
        thread = new Thread(this::run, LIVENESS_NAME);
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Stops the loop: cancels the stream's body subscription, interrupts whatever the thread waits for, and waits
     * for the thread to end, up to the join timeout.
     */
    @Override
    public void close() {
        control.stop();
        Thread running;
        synchronized (this) {
            running = thread;
        }
        if (running == null) {
            return;
        }
        running.interrupt();
        try {
            running.join(settings.joinTimeout());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (running.isAlive()) {
            LOG.warn("The Hue event stream thread did not stop within {}", settings.joinTimeout());
        }
    }

    /** Waits, in real time, for {@code count} events to sit in the buffer of the current connection. For tests. */
    boolean awaitBuffered(int count, Duration patience) throws InterruptedException {
        StreamSession current = session;
        return current != null && current.awaitBuffered(count, patience);
    }

    /** Waits, in real time, for the current connection's stream to end. For tests. */
    boolean awaitStreamEnded(Duration patience) throws InterruptedException {
        StreamSession current = session;
        return current != null && current.awaitEnded(patience);
    }

    synchronized boolean isAlive() {
        return thread != null && thread.isAlive();
    }

    private Liveness liveness() {
        Duration idle = control.idle();
        if (control.stopped() || idle.compareTo(settings.livenessLimit()) <= 0) {
            return Liveness.OK;
        }
        return Liveness.failing("the Hue event stream loop has made no progress for " + idle.toSeconds() + " s");
    }

    private void run() {
        try {
            while (!control.stopped()) {
                StreamSession.End end = connect();
                if (end == StreamSession.End.RETRY && !control.stopped()) {
                    Deadline retryAt = Deadline.after(environment.ticker(), backoff.delay(attempt++));
                    control.pause(retryAt, settings.progressSlice());
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (control.stopped()) {
                LOG.debug("The Hue event stream loop was stopped");
            } else {
                LOG.warn("The Hue event stream loop was interrupted by something other than a close; it ends");
            }
        }
    }

    private StreamSession.End connect() throws InterruptedException {
        StreamSession next = new StreamSession(client, cache, health, control, environment, settings);
        session = next;
        StreamSession.End end;
        try {
            end = next.run();
        } catch (RuntimeException e) {
            LOG.warn("The Hue event stream connection failed unexpectedly: {}", e.getClass().getSimpleName());
            end = StreamSession.End.RETRY;
        }
        if (end == StreamSession.End.RECONNECT_NOW) {
            health.teardownEnded();
        }
        if (end != StreamSession.End.STOPPED) {
            health.attemptEnded();
            long generation = health.generation();
            control.armStale(() -> environment.scheduler().schedule(() -> health.streamStale(generation),
                settings.backoffMax()));
        }
        if (next.stayedCaughtUp(settings.backoffResetAfter())) {
            attempt = 0;
        }
        return end;
    }
}
