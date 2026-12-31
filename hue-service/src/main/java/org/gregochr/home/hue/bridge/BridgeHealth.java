package org.gregochr.home.hue.bridge;

import java.util.Objects;
import java.util.function.Supplier;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides, from the result of every bridge call whatever its source (a command, the liveness probe, the event
 * stream), whether the bridge is online, and tells the {@link BridgeStatusListener} (STEP-3, "Status seam").
 *
 * <p>A hard failure is a refused connection, no route, a TLS failure, a second reset in a row, or two timeouts in
 * a row that each ran the call's own full deadline. A timeout cut short by a command's deadline, and any
 * limiter-deadline failure, say nothing about the bridge and count for nothing. Any hard failure reports
 * {@code online(false)} and, if the bridge had been online, forces the event stream to reconnect at once. Online
 * comes back only from the next catch-up, which needs no command to succeed. If a stream that ended is not caught
 * up again within a set time, the bridge is reported offline too (see {@link #streamStale(long)}).
 *
 * <p>Changes of state are decided under this object's lock but delivered to the listener after it is released,
 * in the order they were decided, by one thread at a time. So a listener may take its own locks, and may even call
 * {@link #record} from inside a callback (the nested call is queued and delivered after the current callback
 * returns), but it must not block for long: whoever is delivering is held up by it. A listener that throws is
 * logged by class and the delivery goes on.
 * How a loss of the stream goes ahead of the views still queued is {@link BridgeNotices}'s.
 */
public final class BridgeHealth {

    private static final Logger LOG = LoggerFactory.getLogger(BridgeHealth.class);
    private static final int HARD_AFTER = 2;
    private static final int UNAUTHORIZED = 401;
    private static final int FORBIDDEN = 403;
    private static final int TOO_MANY = 429;

    private final BridgeNotices notices;
    private volatile boolean closed;
    private volatile Runnable reconnect = () -> { };
    private boolean online;
    private boolean tlsRejected;
    private boolean identityMismatch;
    private boolean tlsReported;
    private boolean keyRejected;
    private boolean attempted;
    private boolean tlsKnown;
    private boolean keyKnown;
    private int resets;
    private int timeouts;
    private long generation;
    private long forced;
    private long ended;

    /**
     * Creates the status component. The bridge starts offline and nothing is reported until something changes.
     *
     * @param listener who to tell
     */
    public BridgeHealth(BridgeStatusListener listener) {
        this.notices = new BridgeNotices(Objects.requireNonNull(listener, "listener"));
        listener.lossesCountedBy(notices::untold);
    }

    /**
     * Sets what to do when a hard failure must force the stream to reconnect.
     *
     * @param forceReconnect called, outside this object's lock, after the listener has been told
     */
    void onForcedReconnect(Runnable forceReconnect) {
        this.reconnect = Objects.requireNonNull(forceReconnect, "forceReconnect");
    }

    /**
     * Stops all later calls to the listener and all later forced reconnects. Calls already queued are dropped. The
     * monitor closes this first on shutdown, so work still in flight cannot reach the listener.
     */
    public void close() {
        closed = true;
        notices.close();
    }

    /**
     * Feeds the rules with the result of a bridge call. Step 3b's executor calls this for every command it makes.
     *
     * @param result what the call came to
     */
    public void record(BridgeResult<?> result) {
        accept(result, false, 0);
    }

    /**
     * Feeds the rules with the result of a bridge call that began when {@link #mark()} was {@code since}. If a
     * catch-up has happened since, the stream has recovered while the call was in flight; if the service has forced
     * a reconnect since, it tore its own connections down while the call was in flight. Either way a result that
     * would take the bridge offline or force a reconnect (an unreachable bridge, a 503, a timeout) describes the
     * bridge as it was before, or the service's own teardown, and is ignored. An answer the bridge did give (a
     * success or an HTTP error) is still recorded.
     *
     * @param result what the call came to
     * @param since {@link #mark()} as it was before the call began
     */
    public void record(BridgeResult<?> result, long since) {
        accept(result, true, since);
    }

    /**
     * Notes the state of the connection before a bridge call, to pass to {@link #record(BridgeResult, long)} with
     * its result. It moves on at every catch-up and at every forced reconnect, so a result from a call that began
     * before either cannot take the bridge offline.
     *
     * @return a token that changes whenever the connection has been recovered or torn down by this service
     */
    public synchronized long mark() {
        return generation + forced;
    }

    private void accept(BridgeResult<?> result, boolean checkMark, long since) {
        if (closed) {
            return;
        }
        boolean force;
        synchronized (this) {
            if (checkMark && generation + forced != since && canTakeOffline(result)) {
                LOG.debug("A late {} result was ignored: the stream caught up or was reconnected since the call began",
                    result.getClass().getSimpleName());
                return;
            }
            force = switch (result) {
                case BridgeResult.Ok<?> ok -> succeeded();
                case BridgeResult.RateLimited<?> limited -> answered(TOO_MANY);
                case BridgeErrors<?> errors -> errors.status() > 0 && answered(errors.status());
                case Unreachable<?> unreachable -> unreachable(unreachable.reason());
                case TimedOut<?> timedOut -> timedOut(timedOut);
                case BridgeResult.Declined<?> declined -> false;
            };
        }
        finish(force);
    }

    private static boolean canTakeOffline(BridgeResult<?> result) {
        return result instanceof Unreachable<?> || result instanceof TimedOut<?>;
    }

    /**
     * The event stream has caught up: the bridge is online, and its identity and certificate are good. The full read
     * that filled the cache on this connection is handed on in the same step, as heard. One step, under one lock: a
     * stale-stream timer goes either wholly before it, and what it said is then overtaken, or after the generation has
     * moved, and says nothing. Nothing else says the stream is heard. A read of a connection that has since been
     * ended (by going offline with the stream held, or by a forced reconnect) restores nothing.
     *
     * @param current gives the cache's current view
     * @param connection {@link #connection()} as it was when the connection the read was made on began
     * @param lossesBefore {@link #losses()} as it was before the read could replace the cache
     * @param noted run if the catch-up is accepted, before anyone can be told of it
     * @return false if that connection has been ended, in which case nothing changed
     */
    boolean caughtUp(Supplier<CacheView> current, long connection, long lossesBefore, Runnable noted) {
        synchronized (this) {
            if (ended != connection) {
                return false;
            }
            // what follows from being told, such as a test's clock, is not to come before this
            noted.run();
            // the values and the fact that they are heard reach the listener together, and ahead of online
            notices.caughtUp(current, lossesBefore);
            catchUp();
        }
        finish(false);
        return true;
    }

    /** How often the stream has been said to be lost: taken before a read, to see afterwards whether it counts. */
    long losses() {
        return notices.losses();
    }

    /** How many connections of the stream this object has ended: a connection notes it as it begins. */
    synchronized long connection() {
        return ended;
    }

    private void catchUp() {
        generation++;
        resets = 0;
        timeouts = 0;
        tlsRejected = false;
        identityMismatch = false;
        reportTls();
        noteTlsAnswered();
        setKeyRejected(false, 0);
        noteKeyAnswered();
        setOnline(true);
        noteAttempted();
    }

    /**
     * The event stream that feeds the cache is gone, or has missed something. To be said before anything it covers is
     * changed.
     */
    void streamLost() {
        notices.lost();
        notices.deliver();
    }

    /** A connection of the event stream has ended: if none had caught up before, the first attempt is over. */
    void attemptEnded() {
        synchronized (this) {
            noteAttempted();
        }
        finish(false);
    }

    private void noteAttempted() {
        if (!attempted) {
            attempted = true;
            notices.tell(BridgeStatusListener::attempted);
        }
    }

    /** A full read named a different bridge from the configured one: a TLS identity failure. */
    void identityMismatch() {
        boolean force;
        synchronized (this) {
            identityMismatch = true;
            force = hardFailure();
            noteTlsAnswered();
        }
        finish(force);
    }

    /**
     * Returns how many catch-ups there have been. The loop notes it when a stream ends and passes it to
     * {@link #streamStale(long)}.
     *
     * @return the number of catch-ups so far
     */
    public synchronized long generation() {
        return generation;
    }

    /**
     * A stream ended and was not caught up again in time: online means caught up, so the bridge is reported
     * offline. It does nothing if a catch-up has happened since {@code sinceGeneration}.
     *
     * @param sinceGeneration {@link #generation()} as it was when the stream ended
     */
    void streamStale(long sinceGeneration) {
        synchronized (this) {
            if (generation != sinceGeneration) {
                return;
            }
            if (online) {
                LOG.warn("The Hue event stream has not caught up again in time; the bridge is reported offline");
            }
            setOnline(false);
        }
        finish(false);
    }

    /**
     * Passes a cache change to the listener, in order with the other changes of state. The view delivered is
     * whatever {@code current} returns when the delivery happens, so a slow delivery can never hand over a view
     * older than one already delivered.
     *
     * @param current gives the cache's current view
     */
    void cacheChanged(Supplier<CacheView> current) {
        if (closed) {
            return;
        }
        notices.changed(current);
        notices.deliver();
    }

    /**
     * Forces the event stream to reconnect now, because something showed that it has missed events or is dead. It
     * does nothing once the health has been closed. The caller must not hold this object's lock.
     */
    void forceReconnect() {
        if (!closed) {
            noteEnded();
            notices.deliver();
            noteForced();
            reconnect.run();
        }
    }

    private void finish(boolean force) {
        notices.deliver();
        if (force && !closed) {
            noteForced();
            reconnect.run();
        }
    }

    /**
     * The loop has finished ending a connection that was forced to reconnect: the abort is asynchronous, so the old
     * session is gone only now. Moves {@link #mark()} on again, so a call that began while the connection was being
     * torn down, and failed because of it, says nothing about the bridge either.
     */
    void teardownEnded() {
        noteForced();
    }

    /** Ends the connection and says the stream is lost in one step: a catch-up refused for it finds both. */
    private synchronized void noteEnded() {
        ended++;
        notices.lost();
    }

    /** Moves {@link #mark()} on, before the reconnect is forced, so calls already in flight become stale. */
    private synchronized void noteForced() {
        forced++;
    }

    /** The bridge answered, so the handshake worked and both streaks are over. */
    private void handshakeWorked() {
        resets = 0;
        timeouts = 0;
        tlsRejected = false;
        reportTls();
        noteTlsAnswered();
    }

    private void noteTlsAnswered() {
        if (!tlsKnown) {
            tlsKnown = true;
            notices.tell(BridgeStatusListener::tlsAnswered);
        }
    }

    private void noteKeyAnswered() {
        if (!keyKnown) {
            keyKnown = true;
            notices.tell(BridgeStatusListener::keyAnswered);
        }
    }

    /** The bridge answered with a success, so the key is good: the only call result that clears a refused key. */
    private boolean succeeded() {
        handshakeWorked();
        setKeyRejected(false, 0);
        noteKeyAnswered();
        return false;
    }

    /**
     * The bridge answered a call with an HTTP status, so the handshake worked and both streaks are over. A 401 or 403
     * says it refused the app key. Any other status (a 429, a 404, a 5xx) says nothing about the key either way, so
     * it neither sets nor clears the flag. Never a hard failure.
     */
    private boolean answered(int status) {
        handshakeWorked();
        if (status == UNAUTHORIZED || status == FORBIDDEN) {
            setKeyRejected(true, status);
            noteKeyAnswered();
        }
        return false;
    }

    /**
     * The bridge answered a call with the 503 it gives while it starts. A probe that lands mid-boot sees it. If the
     * stream was believed live, it died with the bridge: the bridge goes offline and the stream is forced to
     * reconnect. A reboot that falls wholly inside the probe gap is never seen here, and is left to reconciliation.
     * The next 503 finds the bridge offline and so forces nothing more; the loop's backoff paces the retries until a
     * catch-up. A 503 says nothing about the app key.
     */
    private boolean booting() {
        handshakeWorked();
        if (!online) {
            return false;
        }
        ended++;
        notices.lost();
        setOnline(false);
        LOG.warn("The Hue bridge answered that it is starting while the event stream was live; reconnecting");
        return true;
    }

    private boolean unreachable(Reason reason) {
        return switch (reason) {
            case BOOTING -> booting();
            case CONNECT_REFUSED, NO_ROUTE -> hardFailure();
            case TLS -> {
                tlsRejected = true;
                boolean force = hardFailure();
                noteTlsAnswered();
                yield force;
            }
            case RESET -> ++resets >= HARD_AFTER && hardFailure();
        };
    }

    private boolean timedOut(TimedOut<?> timedOut) {
        if (timedOut.stage() != Stage.REQUEST || !timedOut.ownDeadline()) {
            return false;
        }
        return ++timeouts >= HARD_AFTER && hardFailure();
    }

    /** Goes offline. Returns whether the bridge was online, which is when the stream must be forced to reconnect. */
    private boolean hardFailure() {
        resets = 0;
        timeouts = 0;
        reportTls();
        boolean wasOnline = online;
        if (wasOnline) {
            ended++;
            notices.lost();
        }
        setOnline(false);
        if (wasOnline) {
            LOG.warn("The Hue bridge went offline after a hard failure");
        }
        return wasOnline;
    }

    /**
     * Going offline says the stream is lost first, whoever says it: a hard failure raises that flag here, and the
     * stale timer is armed only by the end of a stream, which has raised it already (a second raising would undo a
     * catch-up that was being read at the time).
     */
    private void setOnline(boolean now) {
        if (online != now) {
            online = now;
            notices.tell(l -> l.online(now));
        }
    }

    private void setKeyRejected(boolean now, int status) {
        if (keyRejected == now) {
            return;
        }
        keyRejected = now;
        if (now) {
            LOG.error("The Hue bridge refused the app key (HTTP {}): it may have been revoked or is not valid. "
                + "See docs/SETUP.md, \"Making a new key, or revoking the old one\".", status);
        } else {
            LOG.info("The Hue bridge accepts the app key again");
        }
        notices.tell(l -> l.keyRejected(now));
    }

    private void reportTls() {
        boolean now = tlsRejected || identityMismatch;
        if (tlsReported != now) {
            tlsReported = now;
            if (now) {
                LOG.error("The Hue bridge's TLS check failed: its certificate or identity is not the expected one. "
                    + "The bridge is treated as offline until the check passes again.");
            } else {
                LOG.info("The Hue bridge's TLS check passes again");
            }
            notices.tell(l -> l.tlsFailed(now));
        }
    }
}
