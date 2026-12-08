package org.gregochr.home.deck.events;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.time.Backoff;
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
 * never resets the backoff. Logs name the service and the kind of failure, never a body or a payload.
 */
public final class StreamLoop implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(StreamLoop.class);
    private static final int LONGEST_ATTEMPT = 64;

    private final ServiceName service;
    private final StreamSettings settings;
    private final StreamEnvironment environment;
    private final Freshness freshness;
    private final StreamApplier applier;
    private final Backoff backoff;
    private final HttpClient client;
    private final ExecutorService executor;
    private final StreamSession.Parts parts;
    private final AtomicInteger openConnections = new AtomicInteger();
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition wake = lock.newCondition();
    private volatile boolean stopped;
    private volatile boolean started;
    private volatile Instant progress;
    private volatile StreamSession current;
    private Thread thread;
    private int attempt;
    private boolean failureLogged;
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
     */
    public StreamLoop(ServiceName service, URI eventsUri, StreamSettings settings, StreamEnvironment environment,
            Mirror mirror, Freshness freshness) {
        this.service = service;
        this.settings = settings;
        this.environment = environment;
        this.freshness = freshness;
        this.applier = new StreamApplier(service, mirror);
        this.backoff = new Backoff(settings.backoffInitial(), settings.backoffMax(), environment.random());
        this.executor = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("deck-http-" + service.wire() + "-", 0).factory());
        this.client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(settings.connectTimeout()).executor(executor).build();
        this.progress = environment.clock().instant();
        this.parts = new StreamSession.Parts(client, eventsUri, settings, environment, applier,
            new EnvelopeDecoder(service), freshness, this::touch, openConnections, service);
        environment.liveness().register("deck-events-" + service.wire(), this::liveness);
    }

    /** Starts the {@code deck-events-<service>} thread. */
    public synchronized void start() {
        if (thread != null) {
            throw new IllegalStateException("The " + service.wire() + " stream loop was already started");
        }
        touch();
        started = true;
        thread = new Thread(this::run, "deck-events-" + service.wire());
        thread.setDaemon(true);
        thread.start();
    }

    /** Stops the loop: ends the connection, wakes the thread and waits for it, up to the join timeout. */
    @Override
    public void close() {
        stopped = true;
        StreamSession running = current;
        if (running != null) {
            running.finish(StreamSession.End.STOPPED, "stopped");
        }
        signal();
        Thread joining;
        synchronized (this) {
            joining = thread;
        }
        if (joining != null) {
            joining.interrupt();
            try {
                joining.join(settings.joinTimeout());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (joining.isAlive()) {
                LOG.warn("The {} stream thread did not stop within {}", service.wire(), settings.joinTimeout());
            }
        }
        client.shutdownNow();
        executor.shutdownNow();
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

    private void touch() {
        progress = environment.clock().instant();
    }

    private Liveness liveness() {
        if (!started || stopped) {
            return Liveness.OK;
        }
        Duration idle = Duration.between(progress, environment.clock().instant());
        if (idle.compareTo(settings.livenessLimit()) <= 0) {
            return Liveness.OK;
        }
        return Liveness.failing("the " + service.wire() + " stream loop has made no progress for "
            + idle.toSeconds() + " s");
    }

    private void run() {
        try {
            while (!stopped) {
                StreamSession.Result result = connect();
                if (stopped) {
                    return;
                }
                pause(afterwards(result));
            }
        } catch (InterruptedException e) {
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
        touch();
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
        while (!session.awaitQuiescent(settings.joinTimeout())) {
            if (!warned) {
                LOG.warn("The old {} connection did not stop within {}; no new one is opened until it does",
                    service.wire(), settings.joinTimeout());
                warned = true;
            }
            session.cancel();
        }
    }

    /** Logs how the connection ended, updates the backoff, and returns how long to wait. */
    private Duration afterwards(StreamSession.Result result) {
        Instant now = environment.clock().instant();
        if (result.caughtUpAt() != null && !now.isBefore(result.caughtUpAt().plus(settings.backoffResetAfter()))) {
            attempt = 0;
        }
        if (opened(result.end())) {
            failureLogged = false;
            forbiddenLogged = false;
        }
        logEnd(result);
        Duration base = result.end() == StreamSession.End.FORBIDDEN ? backoff.delay(LONGEST_ATTEMPT)
            : backoff.delay(attempt);
        attempt = Math.min(attempt + 1, LONGEST_ATTEMPT);
        if (result.end() == StreamSession.End.REFUSED) {
            Duration wanted = base.compareTo(result.retryAfter()) >= 0 ? base : result.retryAfter();
            return wanted.compareTo(settings.backoffMax()) > 0 ? settings.backoffMax() : wanted;
        }
        return base;
    }

    private static boolean opened(StreamSession.End end) {
        return end == StreamSession.End.SERVER_CLOSED || end == StreamSession.End.FAILED
            || end == StreamSession.End.IDLE_TIMEOUT || end == StreamSession.End.PROTOCOL_ERROR;
    }

    private void logEnd(StreamSession.Result result) {
        if (result.end() == StreamSession.End.FORBIDDEN) {
            if (!forbiddenLogged) {
                forbiddenLogged = true;
                LOG.error("The {} service refused the adapter's Host: use an IP literal in its URL or add the name to "
                    + "home.allowed-hosts on that service", service.wire());
            }
        } else if (!failureLogged) {
            failureLogged = true;
            LOG.warn("The {} event stream is down: {}", service.wire(), result.reason());
        } else {
            LOG.debug("The {} event stream is still down: {}", service.wire(), result.reason());
        }
    }

    private void pause(Duration delay) throws InterruptedException {
        Instant until = environment.clock().instant().plus(delay);
        lock.lock();
        try {
            while (!stopped && environment.clock().instant().isBefore(until)) {
                touch();
                Instant next = environment.clock().instant().plus(settings.progressSlice());
                environment.waiter().awaitUntil(wake, next.isBefore(until) ? next : until);
            }
        } finally {
            lock.unlock();
        }
        touch();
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
