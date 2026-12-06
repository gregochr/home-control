package org.gregochr.home.platform.web.sse;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Every open event stream, so shutdown can complete them all. Graceful shutdown waits for async requests, and an
 * event stream never ends by itself.
 */
public final class SseSessions {

    private static final Logger LOG = LoggerFactory.getLogger(SseSessions.class);

    private final Set<SseSession> open = ConcurrentHashMap.newKeySet();
    private volatile boolean closing;

    /**
     * Opens a session for a client.
     *
     * @param codec writes events as JSON
     * @param releaseSlot gives back the client's address slot; it is called once
     * @return the session, registered until it closes
     */
    public SseSession open(EventCodec codec, Runnable releaseSlot) {
        SseSession session = new SseSession(codec, releaseSlot, this::closed);
        open.add(session);
        return session;
    }

    /**
     * Stops accepting new streams. Shutdown calls it first: the web server still serves requests until its own,
     * later, shutdown phase, and a client that reconnects at once would otherwise open a stream nothing closes.
     */
    public void beginClosing() {
        closing = true;
    }

    /**
     * Tells whether new streams are refused.
     *
     * @return true once {@link #beginClosing} has been called
     */
    public boolean closing() {
        return closing;
    }

    /**
     * Returns how many streams are open.
     *
     * @return the number of sessions
     */
    public int count() {
        return open.size();
    }

    /**
     * Closes every stream and waits, within one shared budget, for each to finish closing. Never throws.
     *
     * @param budget the longest to wait in total
     */
    public void closeAll(Duration budget) {
        long deadline = System.nanoTime() + budget.toNanos();
        List<SseSession> sessions = List.copyOf(open);
        try {
            for (SseSession session : sessions) {
                long remaining = Math.max(0, deadline - System.nanoTime());
                if (!session.shutdown(Duration.ofNanos(remaining))) {
                    LOG.warn("An event stream did not close within the shutdown budget");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("Interrupted while closing the event streams");
        } catch (RuntimeException e) {
            LOG.error("Closing the event streams failed", e);
        }
    }

    private void closed(SseSession session) {
        open.remove(session);
    }
}
