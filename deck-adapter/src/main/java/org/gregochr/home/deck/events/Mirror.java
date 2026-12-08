package org.gregochr.home.deck.events;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One service's resources as the adapter last heard them: an immutable map from resource path to {@link View},
 * replaced copy-on-write under one lock (the applier holds it for its epoch, {@code seq} and generation checks too).
 * Readers take the current map without locking. It keeps at most {@code maxResources} views, nothing else about the
 * stream, and the latest failed or stale command as the candidate for the deck's error display.
 *
 * <p>It is kept while the service is unreachable, so the deck shows the last known values.
 */
public final class Mirror {

    private static final Logger LOG = LoggerFactory.getLogger(Mirror.class);

    private final ServiceName service;
    private final int maxResources;
    private final MirrorListener listener;
    private final ReentrantLock lock = new ReentrantLock();
    private volatile Map<String, View> views = Map.of();
    private volatile String epoch;
    private volatile CommandOutcome latestFailure;

    /**
     * Creates an empty mirror.
     *
     * @param service the service it mirrors
     * @param maxResources the most views it keeps
     * @param listener told after each applied change
     */
    public Mirror(ServiceName service, int maxResources, MirrorListener listener) {
        this.service = service;
        this.maxResources = maxResources;
        this.listener = listener;
    }

    /**
     * Returns the service this mirror follows.
     *
     * @return the service
     */
    public ServiceName service() {
        return service;
    }

    /**
     * Returns the current views, an immutable map that never changes after it is returned.
     *
     * @return the views by resource path
     */
    public Map<String, View> views() {
        return views;
    }

    /**
     * Returns one view.
     *
     * @param path the resource path, such as {@code rooms/lounge}
     * @return the view, or empty if the mirror has none
     */
    public Optional<View> view(String path) {
        return Optional.ofNullable(views.get(path));
    }

    /**
     * Returns the run of the service the mirror last took a snapshot of.
     *
     * @return the epoch, or null before the first snapshot
     */
    public String epoch() {
        return epoch;
    }

    /**
     * Returns the latest command that failed or was dropped as stale, for the deck's error display.
     *
     * @return the outcome, or null if none has been seen
     */
    public CommandOutcome latestFailure() {
        return latestFailure;
    }

    <T> T locked(Supplier<T> body) {
        lock.lock();
        try {
            return body.get();
        } finally {
            lock.unlock();
        }
    }

    /** Replaces everything. The caller holds the lock. Returns how many views did not fit. */
    int replace(String newEpoch, Map<String, View> incoming) {
        Map<String, View> kept = new HashMap<>();
        int dropped = 0;
        for (Map.Entry<String, View> entry : incoming.entrySet()) {
            if (kept.size() < maxResources) {
                kept.put(entry.getKey(), entry.getValue());
            } else {
                dropped++;
            }
        }
        views = Map.copyOf(kept);
        epoch = newEpoch;
        return dropped;
    }

    /** Sets one view. The caller holds the lock. Returns false if the mirror is full and the path is new. */
    boolean put(String path, View view) {
        if (!views.containsKey(path) && views.size() >= maxResources) {
            return false;
        }
        Map<String, View> next = new HashMap<>(views);
        next.put(path, view);
        views = Map.copyOf(next);
        return true;
    }

    /** Remembers a failure candidate. The caller holds the lock. */
    void failure(CommandOutcome outcome) {
        latestFailure = outcome;
    }

    /** Tells the listener, which the caller must do outside the lock. A listener that throws is logged. */
    void announce() {
        try {
            listener.changed(service);
        } catch (RuntimeException e) {
            LOG.warn("The {} mirror's listener threw {}", service.wire(), e.getClass().getSimpleName());
        }
    }
}
