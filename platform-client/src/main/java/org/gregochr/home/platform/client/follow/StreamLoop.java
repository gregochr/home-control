package org.gregochr.home.platform.client.follow;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Follows one service's event stream for as long as the process runs (STEP-5, "The stream loop"). One platform
 * thread, with the name given to it, runs one {@link StreamSession} after another, and holds <strong>at most one
 * connection</strong> to the service at any time: it cancels the old connection and waits for it to go quiet, up to
 * the join timeout, before it opens the next. If the join times out it opens nothing: it logs once, cancels and waits
 * again, and records no progress meanwhile, so a connection that never ends fails liveness and the watchdog halts the
 * process instead of letting connections pile up.
 *
 * <p>After a connection ends the loop waits a jittered backoff from 1 s doubling to 30 s, reset only once a
 * connection has stayed caught up for 60 s. A 503 waits the larger of the backoff and its {@code Retry-After}, held
 * to 30 s; a 403 (the Host check refused the URL, a configuration error) waits the longest backoff. A protocol error
 * never resets the backoff. An event the handler gives up as {@link UnusableEvent} ends the connection too. The delay
 * those two grew goes back only once the stream is past the event and has then stayed caught up for 60 s with neither
 * again, as its signs of life show; a connection that ends for another reason sooner does not reset it. When a stream
 * that was logged as down gets its snapshot again, the loop logs one INFO "back" line for that outage (the first
 * connect logs nothing). Logs name the service and the kind of failure, never a body or a payload.
 *
 * <p>{@link #pause()} ends the connection and opens no other until {@link #resume()}, which connects at once from the
 * last position. A loop parked in a pause counts as alive. {@link #parked()} says when the pause has taken effect.
 *
 * <p>{@link #close()} may give up waiting for a handler that is still running. A handler's resources may be closed
 * only once {@link #ended()} says so.
 */
public final class StreamLoop {

    private static final Logger LOG = LoggerFactory.getLogger(StreamLoop.class);

    private final FollowedStream stream;
    private final StreamSettings settings;
    private final StreamEnvironment environment;
    private final Freshness freshness;
    private final StreamOrder order;
    private final Reconnects reconnects;
    private final LoopHttp http;
    private final StreamSession.Parts parts;
    private final AtomicInteger openConnections = new AtomicInteger();
    private final Parking parking;
    private volatile boolean stopped;
    private volatile boolean started;
    private volatile boolean paused;
    /** True while the loop's thread waits out a pause. */
    private volatile boolean parked;
    private final AtomicInteger pauses = new AtomicInteger();
    private final LoopProgress progress;
    private volatile StreamSession current;
    private Thread thread;

    /**
     * Creates the loop and registers its liveness check. It does not run until {@link #start()}.
     *
     * @param stream the stream followed, and the names to use
     * @param settings sizes and durations
     * @param environment the clock, scheduler, waiter, jitter source and liveness registry
     * @param freshness the freshness state it feeds
     * @param handler what takes the events
     */
    public StreamLoop(FollowedStream stream, StreamSettings settings, StreamEnvironment environment,
            Freshness freshness, StreamHandler handler) {
        this(stream, settings, environment, freshness, handler, null, () -> { });
    }

    /**
     * As the other constructor, starting from where an earlier run got to.
     *
     * @param stream the stream followed, and the names to use
     * @param settings sizes and durations
     * @param environment the clock, scheduler, waiter, jitter source and liveness registry
     * @param freshness the freshness state it feeds
     * @param handler what takes the events
     * @param start the last event already taken
     */
    public StreamLoop(FollowedStream stream, StreamSettings settings, StreamEnvironment environment,
            Freshness freshness, StreamHandler handler, StreamPosition start) {
        this(stream, settings, environment, freshness, handler, start, () -> { });
    }

    /**
     * The general form, with a seam for tests: {@code beforeTail} runs in whichever thread ends a connection, after
     * the connection is marked ended and before it is closed, so a test can hold that thread.
     */
    StreamLoop(FollowedStream stream, StreamSettings settings, StreamEnvironment environment, Freshness freshness,
            StreamHandler handler, StreamPosition start, Runnable beforeTail) {
        this.stream = stream;
        this.settings = settings;
        this.environment = environment;
        this.freshness = freshness;
        this.parking = new Parking(stream.service(), settings, environment, () -> stopped);
        this.order = new StreamOrder(handler, start);
        this.reconnects = new Reconnects(stream.service(), settings, environment, order::recover);
        this.http = new LoopHttp(stream.httpThreadPrefix(), settings);
        this.progress = new LoopProgress(environment, settings.livenessLimit(), stream.service());
        this.parts = new StreamSession.Parts(http.client(), stream.eventsUri(), settings, environment, order,
            reader(stream, settings), freshness, progress::touch, openConnections, stream, beforeTail,
            reconnects::caughtUp, reconnects::alive);
        environment.liveness().register(stream.livenessName(),
            () -> progress.check(started && !stopped && !parked));
    }

    private static EventReader reader(FollowedStream stream, StreamSettings settings) {
        return new EventReader(stream.service(), settings.maxEventBytes(), settings.reading());
    }

    /** Starts the loop's thread. */
    public synchronized void start() {
        if (thread != null) {
            throw new IllegalStateException("The " + stream.service() + " stream loop was already started");
        }
        progress.touch();
        started = true;
        thread = new Thread(this::run, stream.threadName());
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Stops the loop: ends the connection, wakes the thread and waits for it, up to the join timeout. A call of the
     * handler that is running then cannot be recalled. Only once {@link #ended()} is true is it certain that nothing
     * more reaches the handler, {@link StreamHandler#disconnected()} included: if this gives up, a call that was
     * just about to be made can still be made.
     *
     * @return whether the loop has ended; false if it was still waiting for the handler, which {@link #ended()} can
     *     be asked about later
     */
    public boolean close() {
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
                LOG.warn("The {} stream thread did not stop within {}", stream.service(), settings.joinTimeout());
            }
        }
        order.close();
        http.shutdown();
        return ended();
    }

    /**
     * Whether the loop is over for good: its thread has finished, so no call of the handler made under the ordering
     * lock is running or will be made. A loop that was closed without being started has ended.
     *
     * @return true once the loop has ended
     */
    public synchronized boolean ended() {
        return thread == null ? stopped : !thread.isAlive();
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

    /**
     * Ends the connection and opens no other until {@link #resume()}. It does not wait: an event being handled when
     * it is called is finished, and its position moves if the handler returns. The pause has taken effect only when
     * the connection has ended, which {@link #parked()} says. It may be called from the handler, and before
     * {@link #start()}.
     */
    public void pause() {
        paused = true;
        pauses.incrementAndGet();
        StreamSession running = current;
        if (running != null) {
            running.finish(StreamSession.End.PAUSED, "paused");
        }
        parking.signal();
    }

    /** Ends a pause: the loop connects at once, from the last position. Without a pause it does nothing. */
    public void resume() {
        paused = false;
        parking.signal();
    }

    /**
     * How many connections to the service are open now: at most one.
     *
     * @return the count
     */
    public int openConnections() {
        return openConnections.get();
    }

    /**
     * Whether a pause has taken effect: the connection is over, the handler has been told so, and nothing more reaches
     * it until {@link #resume()}. A caller that must act after the last event waits for this. A loop that was never
     * started is not parked (nothing reaches its handler either). A loop that has {@link #ended()} counts as parked,
     * since nothing more will ever reach the handler.
     *
     * @return true while the loop's thread waits out a pause, and once the loop has ended
     */
    public boolean parked() {
        return parked && paused || ended();
    }

    /** The ordering this loop's connections go through, for a test to hold. */
    StreamOrder order() {
        return order;
    }

    /**
     * Counts how often a snapshot has named a new epoch, which means the service restarted.
     *
     * @return the count
     */
    public int epochChanges() {
        return order.epochChanges();
    }

    /**
     * Counts the payloads that broke the stream's sequence.
     *
     * @return the count
     */
    public int protocolErrors() {
        return order.protocolErrors();
    }

    /**
     * Counts the events the handler gave up as {@link UnusableEvent}, one count for each time.
     *
     * @return the count
     */
    public int skippedEvents() {
        return order.skippedEvents();
    }

    /** The stop without the interrupt: the flag every wait and join checks, and the end of the current connection. */
    void markStopped() {
        stopped = true;
        StreamSession running = current;
        if (running != null) {
            running.finish(StreamSession.End.STOPPED, "stopped");
        }
        parking.signal();
    }

    private void run() {
        try {
            while (!stopped) {
                awaitResume();
                if (stopped) {
                    return;
                }
                int seen = pauses.get();
                StreamSession.Result result = connect();
                if (stopped) {
                    return;
                }
                if (result.end() == StreamSession.End.PAUSED) {
                    reconnects.paused(result);
                } else {
                    // Any pause since the connection began ends the backoff, one already resumed too.
                    parking.waitOut(reconnects.after(result), () -> paused || pauses.get() != seen,
                        progress::touch);
                }
            }
        } catch (InterruptedException e) {
            // An interrupt in connect() has already ended the connection as stopped (StreamSession.run), and the
            // loop is ending, so there is no next connection to protect. A callback of the old one may still be
            // running: disconnected() ends its generation, so it delivers nothing afterwards.
            Thread.currentThread().interrupt();
            if (!stopped) {
                LOG.warn("The {} stream loop was interrupted by something other than a close; it ends",
                    stream.service());
            }
        }
    }

    private void awaitResume() throws InterruptedException {
        while (paused && !stopped) {
            parked = true;
            parking.waitOut(settings.progressSlice(), () -> !paused, progress::touch);
        }
        if (parked) {
            // Progress first: the check must never see a loop that is no longer parked with a stale reading.
            progress.touch();
            parked = false;
        }
    }

    private StreamSession.Result connect() throws InterruptedException {
        StreamOrder.Opening opening = order.begin();
        StreamSession session = new StreamSession(parts, opening.generation(), opening.resumeFrom());
        current = session;
        // A pause that came before the line above found the previous session.
        if (paused) {
            session.finish(StreamSession.End.PAUSED, "paused");
        }
        try {
            StreamSession.Result result;
            try {
                result = session.run();
            } catch (RuntimeException e) {
                String kind = StreamSession.kind(e);
                session.finish(StreamSession.End.OPEN_FAILED, kind);
                result = new StreamSession.Result(StreamSession.End.OPEN_FAILED, kind, Duration.ZERO, null);
            }
            join(session);
            // Read again after the join: the snapshot being handled as the connection ended has caught up by now.
            return new StreamSession.Result(result.end(), result.reason(), result.retryAfter(),
                session.caughtUpTick());
        } finally {
            // Also when a close interrupts the connection, so a handler always hears that one it had is over.
            if (session.opened()) {
                disconnected();
            }
        }
    }

    private void disconnected() {
        try {
            order.disconnected();
        } catch (RuntimeException e) {
            LOG.warn("The {} stream's handler threw {} on a disconnect", stream.service(),
                e.getClass().getSimpleName());
        }
    }

    private void join(StreamSession session) throws InterruptedException {
        boolean warned = false;
        while (!stopped && !session.awaitQuiescent(settings.joinTimeout())) {
            if (!warned) {
                LOG.warn("The old {} connection did not stop within {}; no new one is opened until it does",
                    stream.service(), settings.joinTimeout());
                warned = true;
            } else {
                LOG.debug("The old {} connection has still not stopped", stream.service());
            }
            session.cancel();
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
