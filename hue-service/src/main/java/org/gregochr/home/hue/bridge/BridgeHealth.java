package org.gregochr.home.hue.bridge;

import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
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
 */
public final class BridgeHealth {

    private static final Logger LOG = LoggerFactory.getLogger(BridgeHealth.class);
    private static final int HARD_AFTER = 2;

    private final BridgeStatusListener listener;
    private final Queue<Consumer<BridgeStatusListener>> pending = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean delivering = new AtomicBoolean();
    private volatile boolean closed;
    private volatile Runnable reconnect = () -> { };
    private boolean online;
    private boolean tlsRejected;
    private boolean identityMismatch;
    private boolean tlsReported;
    private int resets;
    private int timeouts;
    private long generation;

    /**
     * Creates the status component. The bridge starts offline and nothing is reported until something changes.
     *
     * @param listener who to tell
     */
    public BridgeHealth(BridgeStatusListener listener) {
        this.listener = Objects.requireNonNull(listener, "listener");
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
        pending.clear();
    }

    /**
     * Feeds the rules with the result of a bridge call. Step 3b's executor calls this for every command it makes.
     *
     * @param result what the call came to
     */
    public void record(BridgeResult<?> result) {
        if (closed) {
            return;
        }
        boolean force;
        synchronized (this) {
            force = switch (result) {
                case BridgeResult.Ok<?> ok -> answered();
                case BridgeResult.RateLimited<?> limited -> answered();
                case BridgeErrors<?> errors -> errors.status() > 0 && answered();
                case Unreachable<?> unreachable -> unreachable(unreachable.reason());
                case TimedOut<?> timedOut -> timedOut(timedOut);
            };
        }
        finish(force);
    }

    /** The event stream has caught up: the bridge is online, and its identity and certificate are good. */
    void caughtUp() {
        synchronized (this) {
            generation++;
            resets = 0;
            timeouts = 0;
            tlsRejected = false;
            identityMismatch = false;
            reportTls();
            setOnline(true);
        }
        finish(false);
    }

    /** A full read named a different bridge from the configured one: a TLS identity failure. */
    void identityMismatch() {
        boolean force;
        synchronized (this) {
            identityMismatch = true;
            force = hardFailure();
        }
        finish(force);
    }

    /**
     * Returns how many catch-ups there have been. The loop notes it when a stream ends and passes it to
     * {@link #streamStale(long)}.
     *
     * @return the number of catch-ups so far
     */
    synchronized long generation() {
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
        pending.add(l -> l.cacheChanged(current.get()));
        deliver();
    }

    private void finish(boolean force) {
        deliver();
        if (force && !closed) {
            reconnect.run();
        }
    }

    /** Delivers everything queued, in order, on one thread at a time. */
    private void deliver() {
        while (!pending.isEmpty() && delivering.compareAndSet(false, true)) {
            try {
                for (Consumer<BridgeStatusListener> next = pending.poll(); next != null; next = pending.poll()) {
                    deliverOne(next);
                }
            } finally {
                delivering.set(false);
            }
        }
    }

    private void deliverOne(Consumer<BridgeStatusListener> call) {
        if (closed) {
            return;
        }
        try {
            call.accept(listener);
        } catch (RuntimeException e) {
            LOG.warn("The bridge status listener threw {}", e.getClass().getSimpleName());
        }
    }

    /** The bridge answered, so the handshake worked and both streaks are over. Never a hard failure. */
    private boolean answered() {
        resets = 0;
        timeouts = 0;
        tlsRejected = false;
        reportTls();
        return false;
    }

    private boolean unreachable(Reason reason) {
        return switch (reason) {
            case BOOTING -> answered();
            case CONNECT_REFUSED, NO_ROUTE -> hardFailure();
            case TLS -> {
                tlsRejected = true;
                yield hardFailure();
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
        setOnline(false);
        if (wasOnline) {
            LOG.warn("The Hue bridge went offline after a hard failure");
        }
        return wasOnline;
    }

    private void setOnline(boolean now) {
        if (online != now) {
            online = now;
            pending.add(l -> l.online(now));
        }
    }

    private void reportTls() {
        boolean now = tlsRejected || identityMismatch;
        if (tlsReported != now) {
            tlsReported = now;
            pending.add(l -> l.tlsFailed(now));
        }
    }
}
