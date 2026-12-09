package org.gregochr.home.platform.web.sse;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Every open event stream, so shutdown can complete them all. Graceful shutdown waits for async requests, and an
 * event stream never ends by itself.
 */
public final class SseSessions {

    private static final Logger LOG = LoggerFactory.getLogger(SseSessions.class);

    private final Set<SseSession> open = ConcurrentHashMap.newKeySet();
    private final Object lock = new Object();
    private volatile boolean closing;

    /**
     * Opens a session for a client.
     *
     * @param codec writes events as JSON
     * @param releaseSlot gives back the client's address slot; it is called once
     * @return the session, registered until it closes
     * @throws CommandRejectedException {@code shutting-down} (503) if shutdown has begun; the slot is released and
     *     nothing is registered. The check and the registration are atomic with {@link #beginClosing} and the
     *     snapshot {@link #closeAll} takes, so a request that passed an earlier check and was suspended cannot add
     *     a stream nothing will close.
     */
    public SseSession open(EventCodec codec, Runnable releaseSlot) {
        synchronized (lock) {
            if (!closing) {
                SseSession session = new SseSession(codec, releaseSlot, this::closed);
                open.add(session);
                return session;
            }
        }
        releaseSlot.run();
        throw new CommandRejectedException(new Problem(ProblemType.SHUTTING_DOWN, "Shutting down",
            "The service is stopping and takes no new event streams", Map.of()));
    }

    /**
     * Stops accepting new streams. Shutdown calls it first: the web server still serves requests until its own,
     * later, shutdown phase, and a client that reconnects at once would otherwise open a stream nothing closes.
     */
    public void beginClosing() {
        synchronized (lock) {
            closing = true;
        }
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
        Deadline deadline = Deadline.after(Ticker.system(), budget);
        List<SseSession> sessions;
        synchronized (lock) {
            sessions = List.copyOf(open);
        }
        try {
            for (SseSession session : sessions) {
                long remaining = Math.max(0, deadline.remainingNanos());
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
