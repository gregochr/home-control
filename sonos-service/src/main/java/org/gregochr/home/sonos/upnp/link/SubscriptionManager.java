package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.PlayerId;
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
    private final LinkClocks clocks;
    private final Scheduler scheduler;
    private final Executor executor;
    private final LinkTimings timings;
    private final PlayerHealth health;
    private final Owner owner;
    private final SubscriptionBook book = new SubscriptionBook();
    private final Unsubscriber unsubscriber;
    private final CallRunner calls;

    SubscriptionManager(GenaClient gena, LinkClocks clocks, Scheduler scheduler, Executor executor,
                        LinkTimings timings, PlayerHealth health, Owner owner) {
        this.gena = gena;
        this.clocks = clocks;
        this.scheduler = scheduler;
        this.executor = executor;
        this.timings = timings;
        this.health = health;
        this.owner = owner;
        this.unsubscriber = new Unsubscriber(gena, book, timings, executor);
        this.calls = new CallRunner(executor, book);
    }

    /**
     * Makes sure a subscription is held or being made. It does nothing while one is live at the same address and
     * boot sequence (so a burst of topology events sends no second SUBSCRIBE), while a failed SUBSCRIBE's backoff
     * has not ended (the retry timer does it then), while eventing is off, or after close.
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
        CompletableFuture<Void> done;
        long generation;
        List<Runnable> after = new ArrayList<>();
        synchronized (book) {
            if (book.closed()) {
                return;
            }
            Entry entry = book.get(key);
            if (entry != null) {
                boolean same = entry.address.equals(address) && entry.bootSeq == bootSeq;
                if (same && (!entry.absent() || entry.retryPending())) {
                    return;
                }
                if (!entry.absent()) {
                    drop(entry, false, after);
                }
            }
            generation = book.begin(key, address, bootSeq, token,
                new Lane(timings.laneCapacity(), executor, owner.sinkFor(key), true),
                timings.subscribeBackoffMin()).generation;
            done = calls.begin();
        }
        after.forEach(Runnable::run);
        String callback = base.get() + "/notify/" + token;
        calls.submit(done, () -> subscribe(key, generation, token, address, callback));
    }

    /**
     * Subscribes again an entry that is {@code Absent} under this generation, and only that: the entry's address and
     * boot sequence are read, and the new SUBSCRIBE claimed, in one step under the lock. If the entry has been
     * removed, replaced (a newer generation) or restarted since the caller decided to restart it, nothing happens,
     * so a late timer or result can neither recreate an unwanted subscription nor drop a replacement.
     */
    private void restart(LinkKey key, long generation) {
        Optional<String> base = owner.callbackBase();
        if (base.isEmpty()) {
            return;
        }
        String token = Tokens.next();
        CompletableFuture<Void> done;
        long next;
        InetSocketAddress address;
        synchronized (book) {
            Entry entry = book.get(key);
            if (book.closed() || entry == null || entry.generation != generation || !entry.absent()) {
                return;
            }
            address = entry.address;
            next = book.begin(key, address, entry.bootSeq, token,
                new Lane(timings.laneCapacity(), executor, owner.sinkFor(key), true),
                timings.subscribeBackoffMin()).generation;
            done = calls.begin();
        }
        String callback = base.get() + "/notify/" + token;
        calls.submit(done, () -> subscribe(key, next, token, address, callback));
    }

    /**
     * Brings the subscriptions in line with the topology. An entry whose address or boot sequence changed, or whose
     * player has left, is dropped with no UNSUBSCRIBE (the SID died with the reboot, or lives at an address that may
     * now be another device). An entry no longer wanted whose player is still there at the same address (the anchor
     * moved) is dropped and, if that player is online, its SIDs, live and lapsing, are unsubscribed, so the
     * lease does not run out (an offline player gets no request). Then each wanted online key is ensured.
     *
     * @param wanted every subscription the topology calls for
     * @param online those of them whose player is online
     */
    void sync(Map<LinkKey, Want> wanted, Set<LinkKey> online) {
        Map<PlayerId, InetSocketAddress> present = new HashMap<>();
        wanted.entrySet().stream().filter(wanting -> online.contains(wanting.getKey()))
            .forEach(wanting -> present.put(wanting.getKey().player(), wanting.getValue().address()));
        List<Runnable> after = new ArrayList<>();
        synchronized (book) {
            for (Entry entry : book.all()) {
                Want want = wanted.get(entry.key);
                if (want == null) {
                    drop(entry, entry.address.equals(present.get(entry.key.player())), after);
                } else if (!want.address().equals(entry.address) || want.bootSeq() != entry.bootSeq) {
                    drop(entry, false, after);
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
        Optional<Runnable> delivery;
        synchronized (book) {
            delivery = book.deliveryOf(token, event, owner::silenceChanged);
        }
        delivery.ifPresent(Runnable::run);
    }

    /** Re-subscribes what has expired on either clock (see {@link Lease}), and forgets lapsing SIDs that ended. */
    void sweep() {
        List<Runnable> after = new ArrayList<>();
        Map<LinkKey, Long> restarts = new LinkedHashMap<>();
        synchronized (book) {
            for (Entry entry : book.expired(clocks)) {
                boolean wasSilent = book.removeSilent(entry.key);
                Lane lane = book.absent(entry);
                after.add(lane::discard);
                after.add(lane::close);
                if (wasSilent) {
                    after.add(owner::silenceChanged);
                }
                restarts.put(entry.key, entry.generation);
            }
        }
        after.forEach(Runnable::run);
        restarts.forEach(this::restart);
    }

    /** How many subscriptions are active or renewing. */
    int activeCount() {
        return book.activeCount();
    }

    /** Whether any subscription has not delivered its first event in time. */
    boolean anySilent() {
        return book.anySilent();
    }

    /** How many entries the book holds, in any state (a test seam). */
    int entryCount() {
        return book.all().size();
    }

    /** How many released SIDs still wait for their renewal's answer (a test seam). */
    int releasedCount() {
        return book.releasedCount();
    }

    /** How many SUBSCRIBEs and renewals have not come back. */
    int inFlight() {
        return calls.size();
    }

    /** Whether {@link #closeAndUnsubscribe()} has been called. */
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
        List<CompletableFuture<Void>> pending;
        synchronized (book) {
            if (book.closed()) {
                return;
            }
            targets = book.close(clocks, Deadline.after(clocks.ticker(), timings.shutdownBudget()));
            pending = calls.pending();
        }
        unsubscriber.unsubscribeAll(targets, pending);
    }

    // ---- SUBSCRIBE ----

    private void subscribe(LinkKey key, long generation, String token, InetSocketAddress address, String callback) {
        Sent sent = Sent.of(clocks, () -> gena.subscribe(address, key.service(), callback, timings.callTimeout()));
        List<Runnable> after = new ArrayList<>();
        synchronized (book) {
            Entry entry = book.get(key);
            if (book.closed() || entry == null || entry.generation != generation
                || !entry.subscribing()) {
                unsubscriber.ifGranted(address, key.service(), sent.result(), after);
            } else {
                subscribed(entry, token, sent, after);
            }
        }
        after.forEach(Runnable::run);
    }

    private void subscribed(Entry entry, String token, Sent sent, List<Runnable> after) {
        LinkKey key = entry.key;
        long generation = entry.generation;
        switch (sent.result().kind()) {
            case GRANTED -> {
                GenaResult.Granted granted = (GenaResult.Granted) sent.result();
                Lane lane = entry.lane;
                activate(entry, token, granted, sent);
                entry.initialTimer = later(timings.initialEventWait(), () -> checkInitial(key, generation));
                after.add(() -> health.reachable(key.player()));
                after.add(() -> lane.resolve(granted.sid()));
                book.takeLapsing(key, clocks).forEach(lapse -> after.add(
                    () -> unsubscriber.unsubscribe(lapse.address(), lapse.key().service(), lapse.sid())));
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

    private void activate(Entry entry, String token, GenaResult.Granted granted, Sent sent) {
        Duration lease = Duration.ofSeconds(granted.timeoutSeconds());
        Duration renewAfter = Duration.ofMillis((long) (lease.toMillis() * timings.renewFraction()));
        entry.state = new SubState.Active(granted.sid(), token, sent.lease(lease));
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
            entry.retryAt = Deadline.after(clocks.ticker(), wait);
            entry.backoff = wait.multipliedBy(2).compareTo(timings.subscribeBackoffMax()) > 0
                ? timings.subscribeBackoffMax() : wait.multipliedBy(2);
            LinkKey key = entry.key;
            long generation = entry.generation;
            entry.retryTimer = later(wait, () -> retry(key, generation));
        }
    }

    /** The retry timer's entry point (package-private so a test can fire a timer whose entry has moved on). */
    void retry(LinkKey key, long generation) {
        restart(key, generation);
    }

    /** The initial-event timer's entry point (package-private for tests, as {@link #retry}). */
    void checkInitial(LinkKey key, long generation) {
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

    /** The renewal timer's entry point (package-private for tests, as {@link #retry}). */
    void renew(LinkKey key, long generation) {
        InetSocketAddress address;
        String sid;
        CompletableFuture<Void> done;
        synchronized (book) {
            Entry entry = book.get(key);
            if (book.closed() || entry == null || entry.generation != generation) {
                return;
            }
            address = entry.address;
            switch (entry.state) {
                case SubState.Active active -> {
                    sid = active.sid();
                    entry.state = new SubState.Renewing(sid, active.token(), active.lease(), false);
                }
                case SubState.Renewing renewing when renewing.retried() -> sid = renewing.sid();
                default -> {
                    return;
                }
            }
            done = calls.begin();
        }
        calls.submit(done, () -> renewed(key, generation, address, sid,
            Sent.of(clocks, () -> gena.renew(address, key.service(), sid, timings.callTimeout()))));
    }

    private void renewed(LinkKey key, long generation, InetSocketAddress address, String sid, Sent sent) {
        List<Runnable> after = new ArrayList<>();
        synchronized (book) {
            Entry entry = book.get(key);
            if (book.closed() || entry == null || entry.generation != generation
                || !(entry.state instanceof SubState.Renewing renewing)) {
                staleRenewal(key, address, sid, sent, after);
            } else {
                renewal(entry, renewing, sent, after);
            }
        }
        after.forEach(Runnable::run);
    }

    /**
     * A renewal's answer for an entry that is gone. If {@link #drop} or the shutdown already unsubscribed the SID
     * the renewal was for, a grant of that same SID is not unsubscribed again (the speaker would answer 412); a grant
     * of any other SID is, as for any stale result.
     */
    private void staleRenewal(LinkKey key, InetSocketAddress address, String sid, Sent sent, List<Runnable> after) {
        boolean released = book.settleReleased(sid);
        boolean sameSid = sent.result() instanceof GenaResult.Granted granted && granted.sid().equals(sid);
        if (!(released && sameSid)) {
            unsubscriber.ifGranted(address, key.service(), sent.result(), after);
        }
    }

    private void renewal(Entry entry, SubState.Renewing renewing, Sent sent, List<Runnable> after) {
        LinkKey key = entry.key;
        switch (sent.result().kind()) {
            case GRANTED -> {
                GenaResult.Granted granted = (GenaResult.Granted) sent.result();
                Lane lane = entry.lane;
                activate(entry, renewing.token(), granted, sent);
                after.add(() -> health.reachable(key.player()));
                if (granted.sid().equals(renewing.sid())) {
                    after.add(lane::releaseHeld);
                } else {
                    adopted(entry, lane, granted.sid(), after);
                }
            }
            case PRECONDITION_FAILED -> {
                long generation = entry.generation;
                fail(entry, false, after);
                after.add(() -> restart(key, generation));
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
                    entry.state = new SubState.Renewing(renewing.sid(), renewing.token(), renewing.lease(), true);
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

    /** A renewal moved to a new SID: the lane adopts it under the lock, as {@code activate} made it the active one. */
    private void adopted(Entry entry, Lane lane, String sid, List<Runnable> after) {
        LinkKey key = entry.key;
        long generation = entry.generation;
        entry.notified = false;
        entry.initialTimer = later(timings.initialEventWait(), () -> checkInitial(key, generation));
        if (lane.adopt(sid)) {
            entry.notified = true;
            if (book.removeSilent(key)) {
                after.add(owner::silenceChanged);
            }
        }
        after.add(lane::resume);
        after.add(() -> owner.fullRead(key));
    }

    /** A renewal failed for good: its SID may still hold a lease, so it is kept as lapsing. */
    private void lapse(Entry entry, SubState.Renewing renewing, boolean retry, List<Runnable> after) {
        book.addLapsing(new Lapsing(entry.key, entry.address, renewing.sid(), renewing.lease()));
        fail(entry, retry, after);
    }

    // ---- unsubscribing and bookkeeping ----

    /**
     * Drops an entry; with {@code release} its SIDs (live and lapsing) are unsubscribed, else forgotten. If the
     * entry is renewing, its live SID is noted as released, so the renewal's own late grant of the same SID is not
     * unsubscribed again ({@link #staleRenewal}).
     */
    private void drop(Entry entry, boolean release, List<Runnable> after) {
        List<Lapsing> held = book.takeSids(entry, clocks);
        if (book.drop(entry)) {
            after.add(owner::silenceChanged);
        }
        if (release) {
            book.noteReleased(entry, held);
            unsubscriber.inBackground(calls, held, after);
        }
    }

    private ScheduledHandle later(Duration delay, Runnable task) {
        return scheduler.schedule(() -> executor.execute(task), delay);
    }
}
