package org.gregochr.home.platform.client.follow;

import java.time.Duration;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.time.Backoff;
import org.gregochr.home.platform.core.time.Ticker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What a {@link StreamLoop} does about a connection that ended: how long to wait before the next one, and the one line
 * each outage gets in the log. Used by the loop's thread, except {@link #caughtUp()} and {@link #alive(long)}, which a
 * stream's thread calls; the loop's thread reads what they change only once the connection is quiet.
 *
 * <p>An event given up as unusable and a payload that broke the sequence follow one rule: the delay they grew goes
 * back only when the stream is past the event and has then stayed caught up for {@code backoffResetAfter}, with
 * neither in between. That is judged only by signs of life, so a connection's end decides nothing about it: silence
 * until an idle timeout is not staying caught up.
 */
final class Reconnects {

    private static final Logger LOG = LoggerFactory.getLogger(StreamLoop.class);
    private static final int LONGEST_ATTEMPT = 64;
    /** The ends that mean a stream had been open, so the next failure starts a new outage in the log. */
    private static final Set<StreamSession.End> OPENED = EnumSet.of(StreamSession.End.SERVER_CLOSED,
        StreamSession.End.FAILED, StreamSession.End.IDLE_TIMEOUT, StreamSession.End.PROTOCOL_ERROR);

    private final String service;
    private final StreamSettings settings;
    private final StreamEnvironment environment;
    private final Backoff backoff;
    private final BooleanSupplier recover;
    private int attempt;
    /** Whether the delay holds a skip or a protocol error that 60 good seconds have not yet followed. */
    private boolean broken;
    /** When the live connection caught up, until it has been judged healthy; null otherwise. */
    private volatile Long since;
    private boolean failureLogged;
    /** True from an outage's "down" line until its "back" line; set by the loop thread, cleared by a stream one. */
    private final AtomicBoolean downLogged = new AtomicBoolean();
    private boolean forbiddenLogged;

    Reconnects(String service, StreamSettings settings, StreamEnvironment environment, BooleanSupplier recover) {
        this.recover = recover;
        this.service = service;
        this.settings = settings;
        this.environment = environment;
        this.backoff = new Backoff(settings.backoffInitial(), settings.backoffMax(), environment.random());
    }

    /** Logs how the connection ended, updates the backoff, and returns how long to wait. */
    Duration after(StreamSession.Result result) {
        since = null;
        resetBackoffAfterHealth(result);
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

    /**
     * The live connection gave a good sign of life (a heartbeat, or an event taken) that arrived at {@code tick}: once
     * it has then been caught up long enough, what broke before is over.
     */
    void alive(long tick) {
        Long from = since;
        if (from != null && tick - from >= Ticker.nanos(settings.backoffResetAfter())
                && recover.getAsBoolean()) {
            since = null;
            if (broken) {
                broken = false;
                attempt = 0;
            }
        }
    }

    /** A pause is not a failure: nothing is logged and nothing is waited out. */
    void paused(StreamSession.Result result) {
        since = null;
        resetBackoffAfterHealth(result);
        if (result.caughtUpTick() != null) {
            failureLogged = false;
            forbiddenLogged = false;
        }
    }

    /** A connection has its snapshot: if the stream was logged as down, this is the one line that says it is back. */
    void caughtUp() {
        if (since == null) {
            since = environment.ticker().getAsLong();
        }
        if (downLogged.compareAndSet(true, false)) {
            LOG.info("The {} event stream is back: it has its snapshot", service);
        }
    }

    private void resetBackoffAfterHealth(StreamSession.Result result) {
        long now = environment.ticker().getAsLong();
        // A connection that breaks never resets the backoff by ending, however long it was healthy before (STEP-5): a
        // service that keeps sending something unreadable is retried at rising intervals, never in a hot loop.
        boolean healthyLongEnough = result.caughtUpTick() != null
            && now - result.caughtUpTick() >= Ticker.nanos(settings.backoffResetAfter());
        boolean breaks = result.end() == StreamSession.End.PROTOCOL_ERROR
            || result.end() == StreamSession.End.SKIPPED;
        if (breaks) {
            broken = true;
        } else if (!broken && healthyLongEnough) {
            attempt = 0;
        }
    }

    private void logEnd(StreamSession.Result result) {
        if (result.end() == StreamSession.End.SKIPPED) {
            // The skip has its own line, once; a stream that keeps coming back to it is not a new outage each time.
            failureLogged = false;
            forbiddenLogged = false;
        } else if (result.end() == StreamSession.End.FORBIDDEN) {
            downLogged.set(true);
            if (!forbiddenLogged) {
                forbiddenLogged = true;
                LOG.error("The {} service refused this client's Host: use an IP literal in its URL or add the name to "
                    + "home.allowed-hosts on that service", service);
            }
        } else if (!failureLogged) {
            failureLogged = true;
            downLogged.set(true);
            LOG.warn("The {} event stream is down: {}", service, result.reason());
        } else {
            LOG.debug("The {} event stream is still down: {}", service, result.reason());
        }
    }
}
