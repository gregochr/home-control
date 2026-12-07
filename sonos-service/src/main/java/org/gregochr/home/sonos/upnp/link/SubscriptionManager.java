package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.upnp.link.SubscriptionBook.Entry;
import org.gregochr.home.sonos.upnp.link.SubscriptionBook.Lapsing;

/**
 * The GENA subscriptions (PLAN 5.7, STEP-4 "Subscriptions"): one SID per (player, service), in the states of the
 * table in STEP-4. Every transition happens under the {@link SubscriptionBook}'s lock, which is never held during
 * I/O. Each entry carries a generation: a result for an older generation is discarded, and a SID it returns is
 * unsubscribed.
 *
 * <p>A failed renewal does not end the speaker's lease, so the old SID is kept as a <em>lapsing</em> SID until its
 * lease would have ended, and is unsubscribed when the entry's next SUBSCRIBE succeeds or at shutdown. At shutdown
 * the book is closed and every generation bumped, so nothing new starts and no late result can reactivate an entry;
 * then every SID held (active, renewing, or lapsing and unexpired) is unsubscribed in parallel within the shutdown
 * budget.
 */
final class SubscriptionManager {

    /**
     * Where a subscription is wanted.
     *
     * @param address the player's address
     * @param bootSeq the player's boot sequence number
     */
    record Want(InetSocketAddress address, long bootSeq) {
    }

    /** What the manager needs from the rest of the link. */
    interface Owner {

        /**
         * The start of the callback URL.
         *
         * @return {@code http://<advertise>:<event-port>}, or empty while eventing is off
         */
        Optional<String> callbackBase();

        /**
         * Where the events of a subscription go.
         *
         * @param key the player and service
         * @return the lane's sink
         */
        Lane.Sink sinkFor(LinkKey key);

        /**
         * Asks for a full read of a service.
         *
         * @param key the player and service
         */
        void fullRead(LinkKey key);

        /** A subscription became silent, or stopped being so. */
        void silenceChanged();
    }

    private final GenaClient gena;
    private final Clock clock;
    private final Scheduler scheduler;
    private final Executor executor;
    private final LinkTimings timings;
    private final PlayerHealth health;
    private final Owner owner;
    private final SubscriptionBook book = new SubscriptionBook();
    private final Set<CompletableFuture<Void>> inFlight = ConcurrentHashMap.newKeySet();

    SubscriptionManager(GenaClient gena, Clock clock, Scheduler scheduler, Executor executor, LinkTimings timings,
                        PlayerHealth health, Owner owner) {
        this.gena = gena;
        this.clock = clock;
        this.scheduler = scheduler;
        this.executor = executor;
        this.timings = timings;
        this.health = health;
        this.owner = owner;
    }

    /**
     * Makes sure a subscription is held or being made. It does nothing while one is live at the same address and
     * boot sequence (so a burst of topology events sends no second SUBSCRIBE), while eventing is off, or after close.
     *
     * @param key the player and service
     * @param address the player's address
     * @param bootSeq the player's boot sequence number
     */
    void ensure(LinkKey key, InetSocketAddress address, long bootSeq) {
        Optional<String> base = owner.callbackBase();
        if (base.isEmpty()) {
            return;
        }
        String token = Tokens.next();
        CompletableFuture<Void> done = new CompletableFuture<>();
        long generation;
        List<Runnable> after = new ArrayList<>();
        synchronized (book) {
            if (book.closed()) {
                return;
            }
            Entry entry = book.get(key);
            if (entry != null && !entry.absent()) {
                if (entry.address.equals(address) && entry.bootSeq == bootSeq) {
                    return;
                }
                drop(entry, after);
            }
            generation = book.begin(key, address, bootSeq, token,
                new Lane(timings.laneCapacity(), executor, owner.sinkFor(key), true),
                timings.subscribeBackoffMin()).generation;
            inFlight.add(done);
        }
        after.forEach(Runnable::run);
        String callback = base.get() + "/notify/" + token;
        executor.execute(() -> run(done, () -> subscribe(key, generation, token, address, callback)));
    }

    /**
     * Brings the subscriptions in line with the topology: an entry for a key that is no longer wanted, or whose
     * address or boot sequence changed, is dropped locally (no UNSUBSCRIBE: the old SID died with the reboot, or
     * lives at an address that may now be another device); then each wanted key whose player is online is ensured.
     *
     * @param wanted every subscription the topology calls for
     * @param online those of them whose player is online
     */
    void sync(Map<LinkKey, Want> wanted, Set<LinkKey> online) {
        List<Runnable> after = new ArrayList<>();
        synchronized (book) {
            for (Entry entry : book.all()) {
                Want want = wanted.get(entry.key);
                if (want == null || !want.address().equals(entry.address) || want.bootSeq() != entry.bootSeq) {
                    drop(entry, after);
                }
            }
        }
        after.forEach(Runnable::run);
        for (LinkKey key : online) {
            ensure(key, wanted.get(key).address(), wanted.get(key).bootSeq());
        }
    }

    /**
     * Finds the subscription a callback token belongs to.
     *
     * @param token the token from a NOTIFY's path
     * @return what the NOTIFY checks need, or empty for a token this process does not hold
     */
    Optional<TokenInfo> lookup(String token) {
        return book.lookup(token);
    }

    /**
     * Hands a checked NOTIFY to its subscription's lane. A NOTIFY clears the subscription's silence.
     *
     * @param token the token from the NOTIFY's path
     * @param event the event
     */
    void deliver(String token, Lane.Event event) {
        Lane lane;
        boolean cleared;
        synchronized (book) {
            Entry entry = book.byToken(token);
            if (entry == null) {
                return;
            }
            entry.notified = true;
            cleared = book.removeSilent(entry.key);
            lane = entry.lane;
        }
        lane.offer(event);
        if (cleared) {
            owner.silenceChanged();
        }
    }

    /** Re-subscribes what the clock says has expired, and forgets lapsing SIDs whose lease has ended. */
    void sweep() {
        List<Runnable> after = new ArrayList<>();
        List<Entry> expired;
        synchronized (book) {
            expired = book.expired(clock.instant());
            expired.forEach(entry -> drop(entry, after));
        }
        after.forEach(Runnable::run);
        expired.forEach(entry -> ensure(entry.key, entry.address, entry.bootSeq));
    }

    /**
     * Counts the live subscriptions.
     *
     * @return how many are active or renewing
     */
    int activeCount() {
        return book.activeCount();
    }

    /**
     * Whether any subscription has not delivered its first event in time.
     *
     * @return true while one is silent
     */
    boolean anySilent() {
        return book.anySilent();
    }

    /**
     * How many SUBSCRIBEs and renewals are still in flight.
     *
     * @return the number of calls that have not come back
     */
    int inFlight() {
        return inFlight.size();
    }

    /**
     * Whether the manager has been closed.
     *
     * @return true after {@link #closeAndUnsubscribe()}
     */
    boolean closed() {
        return book.closed();
    }

    /**
     * Closes the manager and unsubscribes every SID it holds, in parallel, within the shutdown budget. A SUBSCRIBE
     * or renewal still in flight that answers inside the budget has its SID unsubscribed too; one that answers
     * later is left to expire. Later calls do nothing.
     */
    void closeAndUnsubscribe() {
        List<Lapsing> targets;
        List<CompletableFuture<Void>> all;
        synchronized (book) {
            if (book.closed()) {
                return;
            }
            targets = book.close(clock.instant());
            all = new ArrayList<>(inFlight);
        }
        for (Lapsing target : targets) {
            all.add(CompletableFuture.runAsync(() -> unsubscribe(target.address(), target.key().service(),
                target.sid()), executor));
        }
        ShutdownWait.await(all, timings.shutdownBudget().toMillis());
    }

    // ---- SUBSCRIBE ----

    private void subscribe(LinkKey key, long generation, String token, InetSocketAddress address, String callback) {
        GenaResult result = gena.subscribe(address, key.service(), callback, timings.callTimeout());
        List<Runnable> after = new ArrayList<>();
        synchronized (book) {
            Entry entry = book.get(key);
            if (book.closed() || entry == null || entry.generation != generation
                || !entry.subscribing()) {
                stale(address, key.service(), result, after);
            } else {
                subscribed(entry, token, result, after);
            }
        }
        after.forEach(Runnable::run);
    }

    private void subscribed(Entry entry, String token, GenaResult result, List<Runnable> after) {
        LinkKey key = entry.key;
        long generation = entry.generation;
        switch (result.kind()) {
            case GRANTED -> {
                GenaResult.Granted granted = (GenaResult.Granted) result;
                Lane lane = entry.lane;
                activate(entry, token, granted);
                entry.initialTimer = later(timings.initialEventWait(), () -> checkInitial(key, generation));
                after.add(() -> health.reachable(key.player()));
                after.add(() -> lane.resolve(granted.sid()));
                book.takeLapsing(key).forEach(lapse -> after.add(() -> unsubscribe(lapse.address(),
                    lapse.key().service(), lapse.sid())));
            }
            case DISABLED -> {
                fail(entry, false, after);
                after.add(() -> health.apiDisabled(key.player()));
            }
            case UNREACHABLE -> {
                fail(entry, false, after);
                after.add(() -> health.hardFailure(key.player()));
            }
            case TIMED_OUT -> {
                fail(entry, true, after);
                after.add(() -> health.timedOut(key.player()));
            }
            case PRECONDITION_FAILED, OTHER -> fail(entry, true, after);
        }
    }

    private void activate(Entry entry, String token, GenaResult.Granted granted) {
        Instant now = clock.instant();
        Duration lease = Duration.ofSeconds(granted.timeoutSeconds());
        Duration renewAfter = Duration.ofMillis((long) (lease.toMillis() * timings.renewFraction()));
        entry.state = new SubState.Active(granted.sid(), token, now.plus(renewAfter), now.plus(lease));
        entry.backoff = timings.subscribeBackoffMin();
        LinkKey key = entry.key;
        long generation = entry.generation;
        entry.renewTimer.cancel();
        entry.renewTimer = later(renewAfter, () -> renew(key, generation));
    }

    /** Leaves the entry {@code Absent}: its token is forgotten, its lane discarded, and optionally a retry set. */
    private void fail(Entry entry, boolean retry, List<Runnable> after) {
        Lane lane = book.absent(entry);
        after.add(lane::discard);
        after.add(lane::close);
        if (retry) {
            Duration wait = entry.backoff;
            entry.backoff = wait.multipliedBy(2).compareTo(timings.subscribeBackoffMax()) > 0
                ? timings.subscribeBackoffMax() : wait.multipliedBy(2);
            LinkKey key = entry.key;
            long generation = entry.generation;
            entry.retryTimer = later(wait, () -> retry(key, generation));
        }
    }

    private void retry(LinkKey key, long generation) {
        InetSocketAddress address;
        long bootSeq;
        synchronized (book) {
            Entry entry = book.get(key);
            if (book.closed() || entry == null || entry.generation != generation) {
                return;
            }
            address = entry.address;
            bootSeq = entry.bootSeq;
        }
        ensure(key, address, bootSeq);
    }

    private void checkInitial(LinkKey key, long generation) {
        boolean flagged;
        synchronized (book) {
            Entry entry = book.get(key);
            flagged = !book.closed() && entry != null && entry.generation == generation && !entry.notified
                && entry.active() && book.addSilent(key);
        }
        if (flagged) {
            owner.fullRead(key);
            owner.silenceChanged();
        }
    }

    // ---- renewal ----

    private void renew(LinkKey key, long generation) {
        InetSocketAddress address;
        String sid;
        CompletableFuture<Void> done = new CompletableFuture<>();
        synchronized (book) {
            Entry entry = book.get(key);
            if (book.closed() || entry == null || entry.generation != generation) {
                return;
            }
            address = entry.address;
            switch (entry.state) {
                case SubState.Active active -> {
                    sid = active.sid();
                    entry.state = new SubState.Renewing(sid, active.token(), active.expiresAt(), false);
                }
                case SubState.Renewing renewing when renewing.retried() -> sid = renewing.sid();
                default -> {
                    return;
                }
            }
            inFlight.add(done);
        }
        executor.execute(() -> run(done, () -> renewed(key, generation, address,
            gena.renew(address, key.service(), sid, timings.callTimeout()))));
    }

    private void renewed(LinkKey key, long generation, InetSocketAddress address, GenaResult result) {
        List<Runnable> after = new ArrayList<>();
        synchronized (book) {
            Entry entry = book.get(key);
            if (book.closed() || entry == null || entry.generation != generation
                || !(entry.state instanceof SubState.Renewing renewing)) {
                stale(address, key.service(), result, after);
            } else {
                renewal(entry, renewing, result, after);
            }
        }
        after.forEach(Runnable::run);
    }

    private void renewal(Entry entry, SubState.Renewing renewing, GenaResult result, List<Runnable> after) {
        LinkKey key = entry.key;
        switch (result.kind()) {
            case GRANTED -> {
                GenaResult.Granted granted = (GenaResult.Granted) result;
                Lane lane = entry.lane;
                activate(entry, renewing.token(), granted);
                after.add(() -> health.reachable(key.player()));
                if (!granted.sid().equals(renewing.sid())) {
                    after.add(lane::adopt);
                    after.add(() -> owner.fullRead(key));
                }
            }
            case PRECONDITION_FAILED -> {
                InetSocketAddress address = entry.address;
                long bootSeq = entry.bootSeq;
                fail(entry, false, after);
                after.add(() -> ensure(key, address, bootSeq));
            }
            case UNREACHABLE -> {
                lapse(entry, renewing, false, after);
                after.add(() -> health.hardFailure(key.player()));
            }
            case TIMED_OUT -> {
                after.add(() -> health.timedOut(key.player()));
                if (renewing.retried()) {
                    lapse(entry, renewing, true, after);
                } else {
                    entry.state = new SubState.Renewing(renewing.sid(), renewing.token(), renewing.expiresAt(), true);
                    long generation = entry.generation;
                    entry.retryTimer = later(timings.renewRetry(), () -> renew(key, generation));
                }
            }
            case DISABLED -> {
                lapse(entry, renewing, false, after);
                after.add(() -> health.apiDisabled(key.player()));
            }
            case OTHER -> lapse(entry, renewing, true, after);
        }
    }

    /** A renewal failed for good: its SID may still hold a lease, so it is kept as lapsing. */
    private void lapse(Entry entry, SubState.Renewing renewing, boolean retry, List<Runnable> after) {
        book.addLapsing(new Lapsing(entry.key, entry.address, renewing.sid(), renewing.expiresAt()));
        fail(entry, retry, after);
    }

    // ---- unsubscribing and bookkeeping ----

    /** A result for a generation that is gone: a SID it granted is unsubscribed, best effort. */
    private void stale(InetSocketAddress address, EventService service, GenaResult result, List<Runnable> after) {
        if (result instanceof GenaResult.Granted granted) {
            after.add(() -> unsubscribe(address, service, granted.sid()));
        }
    }

    /** Unsubscribes a SID, best effort: once closed, it has what is left of the shutdown budget, if any. */
    private void unsubscribe(InetSocketAddress address, EventService service, String sid) {
        Duration within;
        synchronized (book) {
            within = book.closed()
                ? timings.shutdownBudget().minus(Duration.between(book.closedAt(), clock.instant()))
                : timings.callTimeout();
        }
        if (within.isPositive()) {
            gena.unsubscribe(address, service, sid, within);
        }
    }

    private void drop(Entry entry, List<Runnable> after) {
        if (book.drop(entry)) {
            after.add(owner::silenceChanged);
        }
    }

    private ScheduledHandle later(Duration delay, Runnable task) {
        return scheduler.schedule(() -> executor.execute(task), delay);
    }

    private void run(CompletableFuture<Void> done, Runnable io) {
        try {
            io.run();
        } finally {
            inFlight.remove(done);
            done.complete(null);
        }
    }
}
