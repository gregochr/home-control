package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.upnp.link.SubscriptionBook.Lapsing;

/**
 * Unsubscribes SIDs, best effort. Before shutdown a call has the ordinary call time; once the book is closed it has
 * what is left of the shutdown budget, measured on the monotonic ticker, and nothing if that is gone, so a late
 * result never holds shutdown up.
 */
final class Unsubscriber {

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
        if (within.isPositive()) {
            gena.unsubscribe(address, service, sid, within);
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
     * A renewal's answer for an entry that is gone. If a drop or the shutdown already unsubscribed the SID the
     * renewal was for, a grant of that same SID is not unsubscribed again (the speaker would answer 412); a grant of
     * any other SID is, as for any stale result.
     */
    void ifGrantedUnlessReleased(InetSocketAddress address, EventService service, String renewedSid,
                                 GenaResult result, List<Runnable> after) {
        boolean released = book.settleReleased(renewedSid);
        boolean sameSid = result instanceof GenaResult.Granted granted && granted.sid().equals(renewedSid);
        if (!(released && sameSid)) {
            ifGranted(address, service, result, after);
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
