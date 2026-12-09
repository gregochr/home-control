package org.gregochr.home.deck.events;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Ticker;

/**
 * Whether one service's stream can be trusted right now (STEP-5, "Heartbeat, idle timeout and freshness"):
 * <em>fresh</em> means connected, caught up since this connection opened, and heard from within the fresh window.
 * Only a fresh stream advances its service's {@code *_sync_ts}. Safe to read from any thread.
 *
 * <p>Ages are measured on the monotonic ticker, so a step of the wall clock never makes a quiet stream look fresh or
 * a busy one stale. A host that was suspended counts from its resume where the ticker stops while the host sleeps
 * ({@code System.nanoTime} is {@code CLOCK_MONOTONIC} on Linux, which does; Java does not promise it everywhere).
 */
public final class Freshness {

    /**
     * The link state and the age of the last activity, judged from one reading of the ticker.
     *
     * @param link the link state
     * @param activityAge how long ago the stream was last heard, or null if it never was
     */
    public record Reading(LinkState link, Duration activityAge) {
    }

    /** {@code heard} is the flag for "there is a last activity"; a tick of zero would be a legitimate reading. */
    private record State(boolean connected, boolean caughtUp, boolean heard, long lastActivityTick) {
    }

    private final long windowNanos;
    private final LongSupplier ticker;
    private final AtomicReference<State> state = new AtomicReference<>(new State(false, false, false, 0L));

    /**
     * Creates the state of a stream that has never connected.
     *
     * @param window how recent the last activity must be for the stream to be fresh
     * @param ticker the monotonic source that ages are measured on
     */
    public Freshness(Duration window, LongSupplier ticker) {
        this.windowNanos = Ticker.nanos(window);
        this.ticker = ticker;
    }

    void opened() {
        long now = ticker.getAsLong();
        state.set(new State(true, false, true, now));
    }

    void activity() {
        long now = ticker.getAsLong();
        state.updateAndGet(s -> s.connected() ? new State(true, s.caughtUp(), true, now) : s);
    }

    void caughtUp() {
        state.updateAndGet(s -> s.connected() ? new State(true, true, s.heard(), s.lastActivityTick()) : s);
    }

    void closed() {
        state.updateAndGet(s -> new State(false, false, s.heard(), s.lastActivityTick()));
    }

    /**
     * Tells whether the stream is fresh.
     *
     * @return true if {@link #link} says {@link LinkState#OK}
     */
    public boolean isFresh() {
        return link() == LinkState.OK;
    }

    /**
     * Returns the link state.
     *
     * @return offline without a connection, syncing until caught up, stale after the window, else ok
     */
    public LinkState link() {
        return read().link();
    }

    /**
     * Tells how long ago the stream was last heard.
     *
     * @return the age, or null if the stream was never heard
     */
    public Duration activityAge() {
        return read().activityAge();
    }

    /**
     * Returns the link state and the age together, judged from one reading of the ticker, so a report that shows
     * both never contradicts itself.
     *
     * @return the link state and the age
     */
    public Reading read() {
        // The state first, then the ticker: a writer reads the ticker before it publishes, so the reading taken here
        // is never earlier than the tick in the state, and the age is never negative.
        State s = state.get();
        long now = ticker.getAsLong();
        Duration age = s.heard() ? Duration.ofNanos(now - s.lastActivityTick()) : null;
        return new Reading(linkOf(s, now), age);
    }

    private LinkState linkOf(State s, long now) {
        if (!s.connected()) {
            return LinkState.OFFLINE;
        }
        if (!s.caughtUp()) {
            return LinkState.SYNCING;
        }
        return now - s.lastActivityTick() > windowNanos ? LinkState.STALE : LinkState.OK;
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
