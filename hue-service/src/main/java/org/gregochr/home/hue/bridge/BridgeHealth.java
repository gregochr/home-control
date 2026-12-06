package org.gregochr.home.hue.bridge;

import java.util.Objects;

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
 * comes back only from the next catch-up, which needs no command to succeed.
 *
 * <p>The listener is told while this object's lock is held, so its calls arrive in the order the states changed.
 */
public final class BridgeHealth {

    private static final Logger LOG = LoggerFactory.getLogger(BridgeHealth.class);
    private static final int HARD_AFTER = 2;

    private final BridgeStatusListener listener;
    private volatile Runnable reconnect = () -> { };
    private boolean online;
    private boolean tlsRejected;
    private boolean identityMismatch;
    private boolean tlsReported;
    private int resets;
    private int timeouts;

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
     * Feeds the rules with the result of a bridge call. Step 3b's executor calls this for every command it makes.
     *
     * @param result what the call came to
     */
    public void record(BridgeResult<?> result) {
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
        if (force) {
            reconnect.run();
        }
    }

    /** The event stream has caught up: the bridge is online, and its identity and certificate are good. */
    synchronized void caughtUp() {
        resets = 0;
        timeouts = 0;
        tlsRejected = false;
        identityMismatch = false;
        reportTls();
        setOnline(true);
    }

    /** A full read named a different bridge from the configured one: a TLS identity failure. */
    void identityMismatch() {
        boolean force;
        synchronized (this) {
            identityMismatch = true;
            force = hardFailure();
        }
        if (force) {
            reconnect.run();
        }
    }

    /**
     * Passes a cache change to the listener.
     *
     * @param view the new view
     */
    void cacheChanged(CacheView view) {
        listener.cacheChanged(view);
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
            listener.online(now);
        }
    }

    private void reportTls() {
        boolean now = tlsRejected || identityMismatch;
        if (tlsReported != now) {
            tlsReported = now;
            listener.tlsFailed(now);
        }
    }
}
