package org.gregochr.home.sonos.upnp.link;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs the subscription manager's I/O on the executor and remembers which calls have not come back, so shutdown can
 * wait for them. A call that starts after the book is closed does nothing (unless it is an UNSUBSCRIBE, which is
 * still sent within the shutdown budget), and one the executor rejects is let go rather than left in flight for
 * ever.
 */
final class CallRunner {

    private static final Logger LOG = LoggerFactory.getLogger(CallRunner.class);

    private final Executor executor;
    private final SubscriptionBook book;
    private final Set<CompletableFuture<Void>> inFlight = ConcurrentHashMap.newKeySet();

    CallRunner(Executor executor, SubscriptionBook book) {
        this.executor = executor;
        this.book = book;
    }

    /** Registers a call that is about to be submitted. */
    CompletableFuture<Void> begin() {
        CompletableFuture<Void> done = new CompletableFuture<>();
        inFlight.add(done);
        return done;
    }

    /** Runs {@code io} on the executor unless the book is closed by the time it starts. */
    void submit(CompletableFuture<Void> done, Runnable io) {
        submit(done, io, false);
    }

    /**
     * Runs {@code io} on the executor even if the book has been closed by the time it starts: an UNSUBSCRIBE
     * queued before shutdown must still be sent (it bounds itself by what is left of the shutdown budget).
     */
    void submitEvenIfClosed(CompletableFuture<Void> done, Runnable io) {
        submit(done, io, true);
    }

    private void submit(CompletableFuture<Void> done, Runnable io, boolean evenIfClosed) {
        try {
            executor.execute(() -> {
                try {
                    if (evenIfClosed || !book.closed()) {
                        io.run();
                    }
                } finally {
                    finish(done);
                }
            });
        } catch (RejectedExecutionException e) {
            LOG.warn("A subscription call was rejected by the executor");
            finish(done);
        }
    }

    /** Lets go of a call that was begun but will not be submitted. */
    void finish(CompletableFuture<Void> done) {
        inFlight.remove(done);
        done.complete(null);
    }

    List<CompletableFuture<Void>> pending() {
        return new ArrayList<>(inFlight);
    }

    int size() {
        return inFlight.size();
    }
}
