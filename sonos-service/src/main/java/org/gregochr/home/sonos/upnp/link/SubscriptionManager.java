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

    private final GenaClient gena;
    private final LinkClocks clocks;
    private final Scheduler scheduler;
    private final Executor executor;
    private final LinkTimings timings;
    private final PlayerHealth health;
    private final SubscriptionOwner owner;
    private final SubscriptionBook book = new SubscriptionBook();
    private final Unsubscriber unsubscriber;
    private final CallRunner calls;
    private final Renewals renewals;

    SubscriptionManager(GenaClient gena, LinkClocks clocks, Scheduler scheduler, Executor executor,
                        LinkTimings timings, PlayerHealth health, SubscriptionOwner owner) {
        this.gena = gena;
        this.clocks = clocks;
        this.scheduler = scheduler;
        this.executor = executor;
        this.timings = timings;
        this.health = health;
        this.owner = owner;
        this.unsubscriber = new Unsubscriber(gena, book, timings, executor);
        this.calls = new CallRunner(executor, book);
        this.renewals = new Renewals(gena, clocks, timings, health, owner, book, unsubscriber, calls, steps());
    }

    /** The transitions the renewals share with the rest of the manager. */
    private Renewals.Steps steps() {
        return new Renewals.Steps() {
            @Override
            public void activate(Entry entry, String token, GenaResult.Granted granted, Sent sent) {
                SubscriptionManager.this.activate(entry, token, granted, sent);
            }

            @Override
            public void fail(Entry entry, boolean retry, Sent answer, List<Runnable> after) {
                SubscriptionManager.this.fail(entry, retry, answer, after);
            }

            @Override
            public void restart(LinkKey key, long generation) {
                SubscriptionManager.this.restart(key, generation);
            }

            @Override
            public void checkInitial(LinkKey key, long generation) {
                SubscriptionManager.this.checkInitial(key, generation);
            }

            @Override
            public ScheduledHandle later(Duration delay, Runnable task) {
                return SubscriptionManager.this.later(delay, task);
            }
        };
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
            // not heard until the first event or a read made while it is live
            owner.lost(key);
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
     * Hands a checked NOTIFY to its subscription's lane. A NOTIFY clears the subscription's silence, and one that is
     * accepted is a sign of life of its player.
     *
     * @param token the token from the NOTIFY's path
     * @param event the event
     */
    void deliver(String token, Lane.Event event) {
        Optional<Runnable> delivery;
        Optional<TokenInfo> subscription;
        synchronized (book) {
            subscription = book.lookup(token);
            delivery = book.deliveryOf(token, event, owner::silenceChanged);
        }
        if (delivery.isPresent()) {
            subscription.ifPresent(info -> health.signOfLife(info.key().player()));
            delivery.get().run();
        }
    }

    /** Re-subscribes what has expired on either clock (see {@link Lease}), and forgets lapsing SIDs that ended. */
    void sweep() {
        List<Runnable> after = new ArrayList<>();
        Map<LinkKey, Long> restarts = new LinkedHashMap<>();
        synchronized (book) {
            for (Entry entry : book.expired(clocks)) {
                boolean wasSilent = book.removeSilent(entry.key);
                Lane lane = book.absent(entry);
                owner.lost(entry.key);
                lane.discard();
                // closed under the lock: what was decided before this cannot be applied after what replaces it
                lane.close();
                if (wasSilent) {
                    after.add(book.silence().ended(entry.key));
                    after.add(owner::silenceChanged);
                }
                restarts.put(entry.key, entry.generation);
            }
        }
        after.forEach(Runnable::run);
        restarts.forEach(this::restart);
    }

    /** Whether the last lease granted for a source has ended with no other granted since. It takes no lock. */
    boolean leaseOver(Object source) {
        return book.leaseOver(source, clocks);
    }

    /** Whether a subscription is held, its lease has not run out and its events arrive. */
    boolean live(LinkKey key) {
        synchronized (book) {
            Entry entry = book.get(key);
            return entry != null && entry.held() && !SubscriptionBook.leaseOf(entry).ended(clocks) && !book.silent(key);
        }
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

    /** The generation of a key's entry, or -1 if it has none (a test seam). */
    long generationOf(LinkKey key) {
        synchronized (book) {
            Entry entry = book.get(key);
            return entry == null ? -1 : entry.generation;
        }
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
        Sent sent = Sent.of(clocks, health.mark(key.player()),
            () -> gena.subscribe(address, key.service(), callback, timings.callTimeout()));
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
                after.add(() -> health.reachable(key.player(), sent.mark()));
                entry.afterRefusal = book.silence().grant(key);
                if (entry.afterRefusal) {
                    after.add(book.silence().grantedLine(key));
                }
                after.add(() -> lane.resolve(granted.sid()));
                book.takeLapsing(key, clocks).forEach(lapse -> after.add(
                    () -> unsubscriber.unsubscribe(lapse.address(), lapse.key().service(), lapse.sid())));
            }
            case DISABLED -> {
                fail(entry, false, sent, after);
                after.add(() -> health.apiDisabled(key.player(), sent.mark()));
            }
            case UNREACHABLE -> {
                fail(entry, false, sent, after);
                after.add(() -> renewals.unreachable(key, generation, sent));
            }
            case TIMED_OUT -> {
                fail(entry, true, sent, after);
                after.add(() -> health.timedOut(key.player()));
            }
            case PRECONDITION_FAILED -> {
                fail(entry, true, sent, after);
                after.add(() -> health.answered(key.player(), sent.mark()));
            }
            case OTHER -> fail(entry, true, sent, after);
        }
    }

    private void activate(Entry entry, String token, GenaResult.Granted granted, Sent sent) {
        Duration lease = Duration.ofSeconds(granted.timeoutSeconds());
        Duration renewAfter = Duration.ofMillis((long) (lease.toMillis() * timings.renewFraction()));
        entry.state = new SubState.Active(granted.sid(), token, book.granted(entry.key, sent.lease(lease)));
        entry.backoff = timings.subscribeBackoffMin();
        LinkKey key = entry.key;
        long generation = entry.generation;
        entry.renewTimer.cancel();
        entry.renewTimer = later(renewAfter, () -> renew(key, generation));
    }

    /**
     * Leaves the entry {@code Absent}: its token is forgotten, its lane discarded, and optionally a retry set. A
     * retry means no events can arrive until a SUBSCRIBE is granted, so the key is silent from now, and the first
     * refusal is logged (once, with its kind, until a grant); the first event clears the silence, as ever. With no
     * retry (the API disabled, the speaker unreachable) the key is not silent: player health says why, and a
     * silence left over from an earlier refusal ends here. The refusal stays noted, so a later grant is logged.
     */
    private void fail(Entry entry, boolean retry, Sent answer, List<Runnable> after) {
        // only a subscription that was held is lost: one still being asked for was never heard
        boolean held = entry.held();
        Lane lane = book.absent(entry);
        if (held) {
            owner.lost(entry.key);
        }
        // here, not with what runs later: a gap in what was held is a loss, of this subscription and not the next
        lane.discard();
        lane.close();
        if (retry) {
            renewals.retryLater(entry, answer, after);
        } else if (book.removeSilent(entry.key)) {
            // Not retried, so no refusal is waiting to be granted: player health reports why, not silence.
            after.add(book.silence().ended(entry.key));
            after.add(owner::silenceChanged);
        }
    }

    /** The retry timer's entry point (package-private so a test can fire a timer whose entry has moved on). */
    void retry(LinkKey key, long generation) {
        restart(key, generation);
    }

    /** The initial-event timer's entry point (package-private for tests, as {@link #retry}). */
    void checkInitial(LinkKey key, long generation) {
        boolean read = false;
        boolean newlySilent = false;
        Runnable warning = () -> { };
        synchronized (book) {
            Entry entry = book.get(key);
            if (!book.closed() && entry != null && entry.generation == generation && !entry.notified
                && entry.active()) {
                newlySilent = book.addSilent(key);
                if (newlySilent) {
                    warning = book.silence().unheard(key);
                }
                // A SUBSCRIBE granted after refusals found the key silent already: its read is still due, once.
                read = newlySilent || entry.afterRefusal;
                entry.afterRefusal = false;
                if (newlySilent) {
                    // granted, but nothing arrives: a change would not be heard
                    owner.lost(key);
                }
            }
        }
        // after the loss, so that what the read finds is not taken back by it
        if (read) {
            owner.fullRead(key);
        }
        if (newlySilent) {
            warning.run();
            owner.silenceChanged();
        }
    }

    // ---- renewal ----

    /** The renewal timer's entry point (package-private for tests, as {@link #retry}). */
    void renew(LinkKey key, long generation) {
        renewals.renew(key, generation);
    }

    // ---- unsubscribing and bookkeeping ----

    /**
     * Drops an entry; with {@code release} its SIDs (live and lapsing) are unsubscribed, else forgotten. If the entry
     * is renewing, its renewal is still in flight, and that renewal may yet be granted the same SID: the late grant
     * is unsubscribed again, deliberately. The second UNSUBSCRIBE is the safety net for the first one failing
     * (a timeout, an unreachable speaker, a spent shutdown budget), which would otherwise leave the SID leased for a
     * whole lease; when the first one worked, the speaker answers 412, which is expected and logged at DEBUG.
     */
    private void drop(Entry entry, boolean release, List<Runnable> after) {
        boolean live = entry.held();
        List<Lapsing> held = book.takeSids(entry, clocks);
        if (live) {
            owner.lost(entry.key);
        }
        if (book.drop(entry)) {
            after.add(owner::silenceChanged);
        }
        if (release) {
            unsubscriber.inBackground(calls, held, after);
        }
    }

    private ScheduledHandle later(Duration delay, Runnable task) {
        return scheduler.schedule(() -> executor.execute(task), delay);
    }
}
