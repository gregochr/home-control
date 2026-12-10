package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.upnp.link.SubscriptionBook.Lapsing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Unsubscribes SIDs, best effort. Before shutdown a call has the ordinary call time; once the book is closed it has
 * what is left of the shutdown budget, measured on the monotonic ticker, and nothing if that is gone, so a late
 * result never holds shutdown up. An UNSUBSCRIBE is sent whenever a SID may still hold a lease, so one for a SID the
 * speaker has already dropped (a renewal's late grant of a SID that a drop has just released) is answered 412: that is
 * expected, and is logged at DEBUG.
 */
final class Unsubscriber {

    private static final Logger LOG = LoggerFactory.getLogger(Unsubscriber.class);

    private final GenaClient gena;
    private final SubscriptionBook book;
    private final LinkTimings timings;
    private final Executor executor;

    Unsubscriber(GenaClient gena, SubscriptionBook book, LinkTimings timings, Executor executor) {
        this.gena = gena;
        this.book = book;
        this.timings = timings;
        this.executor = executor;
    }

    void unsubscribe(InetSocketAddress address, EventService service, String sid) {
        Duration within;
        synchronized (book) {
            within = book.closed() ? book.shutdownEnd().remaining() : timings.callTimeout();
        }
        // A budget that is gone sends nothing: the exchange sends no request for a zero or negative time.
        GenaResult result = gena.unsubscribe(address, service, sid, within);
        if (result instanceof GenaResult.PreconditionFailed) {
            LOG.debug("An UNSUBSCRIBE found its SID already gone");
        }
    }

    /**
     * Unsubscribes each SID as a call of {@code calls}, started once the lock is released, so a slow speaker holds
     * nobody up and shutdown waits for the call within its budget. Call it under the book's lock: the calls are
     * registered at once.
     */
    void inBackground(CallRunner calls, List<Lapsing> sids, List<Runnable> after) {
        for (Lapsing sid : sids) {
            CompletableFuture<Void> done = calls.begin();
            after.add(() -> calls.submitEvenIfClosed(done,
                () -> unsubscribe(sid.address(), sid.key().service(), sid.sid())));
        }
    }

    /** A result for a generation that is gone: an SID it granted is unsubscribed, once the lock is released. */
    void ifGranted(InetSocketAddress address, EventService service, GenaResult result, List<Runnable> after) {
        if (result instanceof GenaResult.Granted granted) {
            after.add(() -> unsubscribe(address, service, granted.sid()));
        }
    }

    /**
     * Unsubscribes every target in parallel and waits, with the calls still in flight, for the shutdown budget.
     *
     * @param targets the SIDs that may hold a lease
     * @param inFlight the SUBSCRIBEs and renewals that have not come back
     */
    void unsubscribeAll(List<Lapsing> targets, List<CompletableFuture<Void>> inFlight) {
        List<CompletableFuture<Void>> all = new ArrayList<>(inFlight);
        for (Lapsing target : targets) {
            all.add(CompletableFuture.runAsync(() -> unsubscribe(target.address(), target.key().service(),
                target.sid()), executor));
        }
        ShutdownWait.await(all, timings.shutdownBudget().toMillis());
    }
}
