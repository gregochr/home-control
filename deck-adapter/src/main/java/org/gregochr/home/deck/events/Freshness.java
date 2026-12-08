package org.gregochr.home.deck.events;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Whether one service's stream can be trusted right now (STEP-5, "Heartbeat, idle timeout and freshness"):
 * <em>fresh</em> means connected, caught up since this connection opened, and heard from within the fresh window.
 * Only a fresh stream advances its service's {@code *_sync_ts}. Safe to read from any thread.
 */
public final class Freshness {

    private record State(boolean connected, boolean caughtUp, Instant lastActivity) {
    }

    private final Duration window;
    private final AtomicReference<State> state = new AtomicReference<>(new State(false, false, null));

    /**
     * Creates the state of a stream that has never connected.
     *
     * @param window how recent the last activity must be for the stream to be fresh
     */
    public Freshness(Duration window) {
        this.window = window;
    }

    void opened(Instant now) {
        state.set(new State(true, false, now));
    }

    void activity(Instant now) {
        state.updateAndGet(s -> s.connected() ? new State(true, s.caughtUp(), now) : s);
    }

    void caughtUp() {
        state.updateAndGet(s -> s.connected() ? new State(true, true, s.lastActivity()) : s);
    }

    void closed() {
        state.updateAndGet(s -> new State(false, false, s.lastActivity()));
    }

    /**
     * Tells whether the stream is fresh.
     *
     * @param now the time to judge at
     * @return true if {@link #link} says {@link LinkState#OK}
     */
    public boolean isFresh(Instant now) {
        return link(now) == LinkState.OK;
    }

    /**
     * Returns the link state.
     *
     * @param now the time to judge at
     * @return offline without a connection, syncing until caught up, stale after the window, else ok
     */
    public LinkState link(Instant now) {
        State s = state.get();
        if (!s.connected()) {
            return LinkState.OFFLINE;
        }
        if (!s.caughtUp()) {
            return LinkState.SYNCING;
        }
        return Duration.between(s.lastActivity(), now).compareTo(window) > 0 ? LinkState.STALE : LinkState.OK;
    }

    /**
     * Tells how long ago the stream was last heard.
     *
     * @param now the time to measure from
     * @return the age, or null if the stream was never heard
     */
    public Duration activityAge(Instant now) {
        Instant last = state.get().lastActivity();
        return last == null ? null : Duration.between(last, now);
    }

    /**
     * Tells whether a connection is open.
     *
     * @return true while connected
     */
    public boolean connected() {
        return state.get().connected();
    }
}
