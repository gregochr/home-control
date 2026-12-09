package org.gregochr.home.deck.config;

import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.deck.companion.Pusher;
import org.gregochr.home.deck.deck.VariableFeed;
import org.springframework.context.SmartLifecycle;

/**
 * Starts the Companion pusher and the variable feed before the streams, and stops them after: the streams' phase
 * is the highest, so they stop first, and then the feed stops ticking and the pusher sends its shutdown push
 * ({@code *_link=offline}, within one budget) before its worker ends.
 */
final class VariableLifecycle implements SmartLifecycle {

    /** Below the streams' phase (stopped first) and the web server's. */
    static final int PHASE = Integer.MAX_VALUE - 2;

    private final Pusher pusher;
    private final VariableFeed feed;
    private final AtomicBoolean running = new AtomicBoolean();

    VariableLifecycle(Pusher pusher, VariableFeed feed) {
        this.pusher = pusher;
        this.feed = feed;
    }

    @Override
    public void start() {
        if (running.compareAndSet(false, true)) {
            pusher.start();
            try {
                feed.start();
            } catch (RuntimeException | Error e) {
                running.set(false);
                pusher.shutdown(feed.shutdownValues());
                throw e;
            }
        }
    }

    @Override
    public void stop() {
        if (running.compareAndSet(true, false)) {
            try {
                feed.stop();
            } finally {
                pusher.shutdown(feed.shutdownValues());
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        return PHASE;
    }
}
