package org.gregochr.home.hue.bridge;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What {@link BridgeHealth} has to tell its {@link BridgeStatusListener}: queued in the order it was decided, and
 * delivered by one thread at a time, so nothing waits for a listener. Queueing calls nothing; {@link #deliver()}
 * does.
 *
 * <p>A loss of the stream is never queued (ADR-0045). It is a flag, raised at once and before anything it covers is
 * changed, and looked at for each queued change after what that change tells has been read: so a view that holds
 * something changed after a loss is told after it. A catch-up queued before a loss does not undo it.
 */
final class BridgeNotices {

    /** The name the listener's failures have always been logged under. */
    private static final Logger LOG = LoggerFactory.getLogger(BridgeHealth.class);

    private final BridgeStatusListener listener;
    /** The queued changes; each reads what it tells when it is taken from here, and then says what to call. */
    private final Queue<Supplier<Consumer<BridgeStatusListener>>> pending = new ConcurrentLinkedQueue<>();
    /** How often the stream has been said to be lost. */
    private final AtomicLong losses = new AtomicLong();
    /** As many of them as the listener has taken in; written only by whoever is delivering. */
    private volatile long lossesTold;
    private final AtomicBoolean delivering = new AtomicBoolean();
    private volatile boolean closed;

    BridgeNotices(BridgeStatusListener listener) {
        this.listener = listener;
    }

    /** Queues a change that has nothing to read. */
    void tell(Consumer<BridgeStatusListener> call) {
        pending.add(() -> call);
    }

    /** Queues a change of the cache; the view told is the one {@code current} returns when it is delivered. */
    void changed(Supplier<CacheView> current) {
        pending.add(() -> {
            CacheView view = current.get();
            return l -> l.cacheChanged(view);
        });
    }

    /** How often the stream has been said to be lost so far. */
    long losses() {
        return losses.get();
    }

    /** Whether a loss has been counted that the listener has not yet been told of, all the way through. */
    boolean untold() {
        return losses.get() != lossesTold;
    }

    /** Queues a catch-up: the view, as heard unless the stream has been lost since there were this many losses. */
    void caughtUp(Supplier<CacheView> current, long lostBefore) {
        pending.add(() -> {
            CacheView view = current.get();
            return l -> {
                // if lost since, the flag has been told ahead of this
                if (lossesTold == lostBefore) {
                    l.caughtUp(view);
                } else {
                    l.cacheChanged(view);
                }
            };
        });
    }

    /** Raises the flag of a loss of the stream. */
    void lost() {
        losses.incrementAndGet();
    }

    /** Stops all later calls to the listener, and drops those queued. */
    void close() {
        closed = true;
        pending.clear();
    }

    /** Delivers everything queued and any loss not yet told, unless another thread is doing so. */
    void deliver() {
        while ((!pending.isEmpty() || losses.get() != lossesTold) && delivering.compareAndSet(false, true)) {
            try {
                for (var next = pending.poll(); next != null; next = pending.poll()) {
                    deliverNext(next);
                }
                tellLoss();
            } finally {
                delivering.set(false);
            }
        }
    }

    /** Reads what the change tells first: whatever it then holds, the flag that covers it is up by now. */
    private void deliverNext(Supplier<Consumer<BridgeStatusListener>> next) {
        Consumer<BridgeStatusListener> call;
        try {
            call = next.get();
        } catch (RuntimeException e) {
            LOG.warn("What the bridge status listener was to be told could not be read: {}",
                e.getClass().getSimpleName());
            return;
        }
        tellLoss();
        call(call);
    }

    private void tellLoss() {
        long now = losses.get();
        if (now != lossesTold) {
            call(BridgeStatusListener::streamLost);
            // only now: until the listener has taken it in, what it reports asks here
            lossesTold = now;
        }
    }

    private void call(Consumer<BridgeStatusListener> call) {
        if (closed) {
            return;
        }
        try {
            call.accept(listener);
        } catch (RuntimeException e) {
            LOG.warn("The bridge status listener threw {}", e.getClass().getSimpleName());
        }
    }
}
