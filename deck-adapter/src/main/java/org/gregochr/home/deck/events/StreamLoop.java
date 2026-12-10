package org.gregochr.home.deck.events;

import java.net.URI;
import java.time.Duration;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.platform.core.time.Backoff;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Follows one service's event stream for as long as the process runs (STEP-5, "The stream loop"). One platform
 * thread named {@code deck-events-<service>} runs one {@link StreamSession} after another, and holds <strong>at most
 * one connection</strong> to the service at any time: it cancels the old connection and waits for it to go quiet, up
 * to the join timeout, before it opens the next. If the join times out it opens nothing: it logs once, cancels and
 * waits again, and records no progress meanwhile, so a connection that never ends fails liveness and the watchdog
 * halts the process instead of letting connections pile up.
 *
 * <p>After a connection ends the loop waits a jittered backoff from 1 s doubling to 30 s, reset only once a
 * connection has stayed caught up for 60 s. A 503 waits the larger of the backoff and its {@code Retry-After}, held
 * to 30 s; a 403 (the Host check refused the URL, a configuration error) waits the longest backoff. A protocol error
 * never resets the backoff. When a stream that was logged as down gets its snapshot again, the loop logs one INFO
 * "back" line for that outage (the first connect logs nothing). Logs name the service and the kind of failure,
 * never a body or a payload.
 */
public final class StreamLoop implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(StreamLoop.class);
    private static final int LONGEST_ATTEMPT = 64;
    /** The ends that mean a stream had been open, so the next failure starts a new outage in the log. */
    private static final Set<StreamSession.End> OPENED = EnumSet.of(StreamSession.End.SERVER_CLOSED,
        StreamSession.End.FAILED, StreamSession.End.IDLE_TIMEOUT, StreamSession.End.PROTOCOL_ERROR);

    private final ServiceName service;
    private final StreamSettings settings;
    private final StreamEnvironment environment;
    private final Freshness freshness;
    private final StreamApplier applier;
    private final Backoff backoff;
    private final LoopHttp http;
    private final StreamSession.Parts parts;
    private final AtomicInteger openConnections = new AtomicInteger();
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition wake = lock.newCondition();
    private volatile boolean stopped;
    private volatile boolean started;
    private final LoopProgress progress;
    private volatile StreamSession current;
    private Thread thread;
    private int attempt;
    private boolean failureLogged;
    /** True from an outage's "down" line until its "back" line; set by the loop thread, cleared by a stream one. */
    private final AtomicBoolean downLogged = new AtomicBoolean();
    private boolean forbiddenLogged;

    /**
     * Creates the loop and registers its liveness check. It does not run until {@link #start()}.
     *
     * @param service the service followed
     * @param eventsUri the service's {@code /v1/events} URI
     * @param settings sizes and durations
     * @param environment the clock, scheduler, waiter, jitter source and liveness registry
     * @param mirror the mirror it keeps
     * @param freshness the freshness state it feeds
     * @param clientId the {@code X-Client-Id} of the deck's buttons: only that client's failed commands are kept
     */
    public StreamLoop(ServiceName service, URI eventsUri, StreamSettings settings, StreamEnvironment environment,
            Mirror mirror, Freshness freshness, String clientId) {
        this(service, eventsUri, settings, environment, mirror, freshness, clientId, () -> { });
    }

    /**
     * As the public constructor, with a seam for tests: {@code beforeTail} runs in whichever thread ends a
     * connection, after the connection is marked ended and before it is closed, so a test can hold that thread.
     */
    StreamLoop(ServiceName service, URI eventsUri, StreamSettings settings, StreamEnvironment environment,
            Mirror mirror, Freshness freshness, String clientId, Runnable beforeTail) {
        this.service = service;
        this.settings = settings;
        this.environment = environment;
        this.freshness = freshness;
        this.applier = new StreamApplier(service, mirror, clientId);
        this.backoff = new Backoff(settings.backoffInitial(), settings.backoffMax(), environment.random());
        this.http = new LoopHttp(service, settings);
        this.progress = new LoopProgress(environment, settings.livenessLimit(), service.wire());
        this.parts = new StreamSession.Parts(http.client(), eventsUri, settings, environment, applier,
            new EnvelopeDecoder(service), freshness, progress::touch, openConnections, service, beforeTail,
            this::caughtUp);
        environment.liveness().register("deck-events-" + service.wire(), () -> progress.check(started && !stopped));
    }

    /** Starts the {@code deck-events-<service>} thread. */
    public synchronized void start() {
        if (thread != null) {
            throw new IllegalStateException("The " + service.wire() + " stream loop was already started");
        }
        progress.touch();
        started = true;
        thread = new Thread(this::run, "deck-events-" + service.wire());
        thread.setDaemon(true);
        thread.start();
    }

    /** Stops the loop: ends the connection, wakes the thread and waits for it, up to the join timeout. */
    @Override
    public void close() {
        requestStop();
        Thread joining;
        synchronized (this) {
            joining = thread;
        }
        if (joining != null) {
            try {
                joining.join(settings.joinTimeout());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (joining.isAlive()) {
                LOG.warn("The {} stream thread did not stop within {}", service.wire(), settings.joinTimeout());
            }
        }
        http.shutdown();
    }

    /**
     * Asks the loop to stop without waiting for it: ends the connection, wakes the thread and interrupts it. A
     * caller with several loops asks them all before it waits for any, so they stop together.
     */
    public void requestStop() {
        markStopped();
        Thread stopping;
        synchronized (this) {
            stopping = thread;
        }
        if (stopping != null) {
            stopping.interrupt();
        }
    }

    /** How many connections to the service are open now: at most one. */
    int openConnections() {
        return openConnections.get();
    }

    /**
     * Counts how often a snapshot has named a new epoch, which means the service restarted.
     *
     * @return the count
     */
    public int epochChanges() {
        return applier.epochChanges();
    }

    /**
     * Counts the payloads that broke the stream's sequence.
     *
     * @return the count
     */
    public int protocolErrors() {
        return applier.protocolErrors();
    }

    /** The stop without the interrupt: the flag every wait and join checks, and the end of the current connection. */
    void markStopped() {
        stopped = true;
        StreamSession running = current;
        if (running != null) {
            running.finish(StreamSession.End.STOPPED, "stopped");
        }
        signal();
    }

    private void run() {
        try {
            while (!stopped) {
                StreamSession.Result result = connect();
                if (stopped) {
                    return;
                }
                waitOut(afterwards(result));
            }
        } catch (InterruptedException e) {
            // An interrupt in connect() has already ended the connection as stopped (StreamSession.run), and the
            // loop is ending, so there is no next connection to protect and no join to do.
            Thread.currentThread().interrupt();
            if (!stopped) {
                LOG.warn("The {} stream loop was interrupted by something other than a close; it ends",
                    service.wire());
            }
        }
    }

    private StreamSession.Result connect() throws InterruptedException {
        String resumeFrom = applier.lastEventId();
        long generation = applier.begin(resumeFrom != null);
        StreamSession session = new StreamSession(parts, generation, resumeFrom);
        current = session;
        StreamSession.Result result;
        try {
            result = session.run();
        } catch (RuntimeException e) {
            String kind = StreamSession.kind(e);
            session.finish(StreamSession.End.OPEN_FAILED, kind);
            result = new StreamSession.Result(StreamSession.End.OPEN_FAILED, kind, Duration.ZERO, null);
        }
        join(session);
        return result;
    }

    private void join(StreamSession session) throws InterruptedException {
        boolean warned = false;
        while (!stopped && !session.awaitQuiescent(settings.joinTimeout())) {
            if (!warned) {
                LOG.warn("The old {} connection did not stop within {}; no new one is opened until it does",
                    service.wire(), settings.joinTimeout());
                warned = true;
            } else {
                LOG.debug("The old {} connection has still not stopped", service.wire());
            }
            session.cancel();
        }
    }

    /** Logs how the connection ended, updates the backoff, and returns how long to wait. */
    private Duration afterwards(StreamSession.Result result) {
        long now = environment.ticker().getAsLong();
        // A protocol error never resets the backoff, however long the connection was healthy before it (STEP-5): a
        // service that keeps sending something unreadable is retried at rising intervals, never in a hot loop.
        boolean healthyLongEnough = result.caughtUpTick() != null
            && now - result.caughtUpTick() >= Ticker.nanos(settings.backoffResetAfter());
        if (healthyLongEnough && result.end() != StreamSession.End.PROTOCOL_ERROR) {
            attempt = 0;
        }
        if (OPENED.contains(result.end())) {
            failureLogged = false;
            forbiddenLogged = false;
        }
        logEnd(result);
        Duration base = result.end() == StreamSession.End.FORBIDDEN ? backoff.delay(LONGEST_ATTEMPT)
            : backoff.delay(attempt);
        attempt = Math.min(attempt + 1, LONGEST_ATTEMPT);
        // retryAfter is zero unless the service answered 503 with one
        return Collections.min(List.of(Collections.max(List.of(base, result.retryAfter())), settings.backoffMax()));
    }

    private void logEnd(StreamSession.Result result) {
        if (result.end() == StreamSession.End.FORBIDDEN) {
            downLogged.set(true);
            if (!forbiddenLogged) {
                forbiddenLogged = true;
                LOG.error("The {} service refused the adapter's Host: use an IP literal in its URL or add the name to "
                    + "home.allowed-hosts on that service", service.wire());
            }
        } else if (!failureLogged) {
            failureLogged = true;
            downLogged.set(true);
            LOG.warn("The {} event stream is down: {}", service.wire(), result.reason());
        } else {
            LOG.debug("The {} event stream is still down: {}", service.wire(), result.reason());
        }
    }

    /** A connection has its snapshot: if the stream was logged as down, this is the one line that says it is back. */
    private void caughtUp() {
        if (downLogged.compareAndSet(true, false)) {
            LOG.info("The {} event stream is back: it has its snapshot", service.wire());
        }
    }

    /** The backoff wait. A waiter that fails is logged and the wait ends early, so the loop is never lost to it. */
    private void waitOut(Duration delay) throws InterruptedException {
        try {
            pause(delay);
        } catch (RuntimeException e) {
            LOG.warn("The {} stream loop's wait failed with {}; it reconnects now", service.wire(),
                e.getClass().getSimpleName());
        }
    }

    private void pause(Duration delay) throws InterruptedException {
        Deadline until = Deadline.after(environment.ticker(), delay);
        lock.lock();
        try {
            while (!stopped && !until.hasPassed()) {
                progress.touch();
                environment.waiter().awaitUntil(wake, until.atMost(settings.progressSlice()));
            }
        } finally {
            lock.unlock();
        }
    }

    private void signal() {
        lock.lock();
        try {
            wake.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns the freshness state the loop feeds.
     *
     * @return the state
     */
    public Freshness freshness() {
        return freshness;
    }
}
