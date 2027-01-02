package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.sonos.upnp.link.SubscriptionBook.Entry;
import org.gregochr.home.sonos.upnp.link.SubscriptionBook.Lapsing;

/**
 * The renewal half of the subscription state table (STEP-4 "Subscriptions"): an {@code Active} entry becomes
 * {@code Renewing} when its timer fires, and the speaker's answer moves it on. Every transition happens under the
 * {@link SubscriptionBook}'s lock, as the manager's do; a result for an entry that is gone, or no longer renewing, is
 * stale, and a SID it grants is unsubscribed.
 */
final class Renewals {

    /** The transitions the renewals share with the {@link SubscriptionManager}. */
    interface Steps {

        /**
         * Makes a granted SID the entry's active one and schedules its next renewal.
         *
         * @param entry the entry
         * @param token the entry's callback token
         * @param granted what the speaker granted
         * @param sent the call, for when its lease began
         */
        void activate(Entry entry, String token, GenaResult.Granted granted, Sent sent);

        /**
         * Leaves the entry {@code Absent}, optionally with a retry.
         *
         * @param entry the entry
         * @param retry whether to set a retry timer
         * @param answer what the speaker answered, for the log of a retry
         * @param after what to run once the lock is released
         */
        void fail(Entry entry, boolean retry, Sent answer, List<Runnable> after);

        /**
         * Subscribes again an entry that is {@code Absent} under this generation.
         *
         * @param key the player and service
         * @param generation the generation the caller saw
         */
        void restart(LinkKey key, long generation);

        /**
         * Checks, when the wait ends, whether the subscription has heard from the speaker.
         *
         * @param key the player and service
         * @param generation the generation the timer was set for
         */
        void checkInitial(LinkKey key, long generation);

        /**
         * Runs a task on the executor after a delay.
         *
         * @param delay the wait
         * @param task the task
         * @return the timer's handle
         */
        ScheduledHandle later(Duration delay, Runnable task);
    }

    private final GenaClient gena;
    private final LinkClocks clocks;
    private final LinkTimings timings;
    private final PlayerHealth health;
    private final SubscriptionOwner owner;
    private final SubscriptionBook book;
    private final Unsubscriber unsubscriber;
    private final CallRunner calls;
    private final Steps steps;

    Renewals(GenaClient gena, LinkClocks clocks, LinkTimings timings, PlayerHealth health,
             SubscriptionOwner owner, SubscriptionBook book, Unsubscriber unsubscriber, CallRunner calls,
             Steps steps) {
        this.gena = gena;
        this.clocks = clocks;
        this.timings = timings;
        this.health = health;
        this.owner = owner;
        this.book = book;
        this.unsubscriber = unsubscriber;
        this.calls = calls;
        this.steps = steps;
    }

    /**
     * The renewal timer's entry point: renews an {@code Active} entry of this generation, or a {@code Renewing} one
     * whose first try timed out. Nothing happens for an entry that is gone, of another generation, or in any other
     * state (an {@code Absent} entry waits for its restart).
     *
     * @param key the player and service
     * @param generation the generation the timer was set for
     */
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
        calls.submit(done, () -> {
            renewed(key, generation, address, Sent.of(clocks, health.mark(key.player()),
                () -> gena.renew(address, key.service(), sid, timings.callTimeout())));
        });
    }

    private void renewed(LinkKey key, long generation, InetSocketAddress address, Sent sent) {
        List<Runnable> after = new ArrayList<>();
        synchronized (book) {
            Entry entry = book.get(key);
            if (book.closed() || entry == null || entry.generation != generation
                || !(entry.state instanceof SubState.Renewing renewing)) {
                unsubscriber.ifGranted(address, key.service(), sent.result(), after);
            } else {
                renewal(entry, renewing, sent, after);
            }
        }
        after.forEach(Runnable::run);
    }

    private void renewal(Entry entry, SubState.Renewing renewing, Sent sent, List<Runnable> after) {
        LinkKey key = entry.key;
        switch (sent.result().kind()) {
            case GRANTED -> {
                GenaResult.Granted granted = (GenaResult.Granted) sent.result();
                Lane lane = entry.lane;
                boolean late = renewing.lease().ended(clocks);
                steps.activate(entry, renewing.token(), granted, sent);
                after.add(() -> health.reachable(key.player(), sent.mark()));
                long lapsed = Sources.NOT_COUNTED;
                if (late) {
                    // the lease had run out before the speaker answered, so events may not have been sent
                    lapsed = owner.lost(key);
                    after.add(() -> owner.fullRead(key));
                }
                if (granted.sid().equals(renewing.sid())) {
                    after.add(lane::releaseHeld);
                } else {
                    adopted(entry, lane, granted.sid(), lapsed, after);
                }
            }
            case PRECONDITION_FAILED -> {
                long generation = entry.generation;
                steps.fail(entry, false, sent, after);
                after.add(() -> health.answered(key.player(), sent.mark()));
                after.add(() -> steps.restart(key, generation));
            }
            case UNREACHABLE -> {
                lapse(entry, renewing, false, sent, after);
                long generation = entry.generation;
                after.add(() -> unreachable(key, generation, sent));
            }
            case TIMED_OUT -> {
                after.add(() -> health.timedOut(key.player()));
                if (renewing.retried()) {
                    lapse(entry, renewing, true, sent, after);
                } else {
                    entry.state = new SubState.Renewing(renewing.sid(), renewing.token(), renewing.lease(), true);
                    long generation = entry.generation;
                    entry.retryTimer = steps.later(timings.renewRetry(), () -> renew(key, generation));
                }
            }
            case DISABLED -> {
                lapse(entry, renewing, false, sent, after);
                after.add(() -> health.apiDisabled(key.player(), sent.mark()));
            }
            case OTHER -> lapse(entry, renewing, true, sent, after);
        }
    }

    /** A renewal moved to a new SID: the lane adopts it under the lock, as {@code activate} made it the active one. */
    private void adopted(Entry entry, Lane lane, String sid, long lapsed, List<Runnable> after) {
        LinkKey key = entry.key;
        long generation = entry.generation;
        entry.notified = false;
        entry.initialTimer = steps.later(timings.initialEventWait(), () -> steps.checkInitial(key, generation));
        // the loss before the adoption: what the new SID sends, held until now or not, is heard after it
        long moved = owner.lost(key);
        // only what arrived with nothing lost but by this answer is said to be newer than its losses; a loss that
        // came between the two of them, as health's may, leaves every held event as it arrived
        boolean alone = lapsed == Sources.NOT_COUNTED || moved == lapsed + 1;
        long first = lapsed == Sources.NOT_COUNTED ? moved : lapsed;
        if (lane.adopt(sid, alone ? first - 1 : Sources.NOT_COUNTED, moved)) {
            entry.notified = true;
            if (book.removeSilent(key)) {
                after.add(book.silence().ended(key));
                after.add(owner::silenceChanged);
            }
        }
        after.add(lane::resume);
        after.add(() -> owner.fullRead(key));
    }

    /** A renewal failed for good: its SID may still hold a lease, so it is kept as lapsing. */
    private void lapse(Entry entry, SubState.Renewing renewing, boolean retry, Sent answer,
                       List<Runnable> after) {
        book.addLapsing(new Lapsing(entry.key, entry.address, renewing.sid(), renewing.lease()));
        steps.fail(entry, retry, answer, after);
    }

    /** Marks an {@code Absent} entry's key silent and sets its retry; the book's lock is held. */
    void retryLater(Entry entry, Sent answer, List<Runnable> after) {
        LinkKey failed = entry.key;
        if (book.addSilent(failed)) {
            after.add(owner::silenceChanged);
        }
        if (book.silence().refuse(failed)) {
            after.add(book.silence().refusedLine(failed, answer.result()));
        }
        Duration wait = entry.backoff;
        entry.retryAt = Deadline.after(clocks.ticker(), wait);
        entry.backoff = wait.multipliedBy(2).compareTo(timings.subscribeBackoffMax()) > 0
            ? timings.subscribeBackoffMax() : wait.multipliedBy(2);
        long generation = entry.generation;
        entry.retryTimer = steps.later(wait, () -> steps.restart(failed, generation));
    }

    /**
     * A SUBSCRIBE or renewal could not connect, and its entry was left without a retry, for the player's return to
     * subscribe it again. If health did not count the failure the player may stay online and never return, so the
     * entry is retried with the backoff, if nothing has moved it on since. Called with no lock held.
     */
    void unreachable(LinkKey key, long generation, Sent answer) {
        if (health.hardFailure(key.player(), answer.mark())) {
            return;
        }
        List<Runnable> after = new ArrayList<>();
        synchronized (book) {
            Entry entry = book.get(key);
            if (!book.closed() && entry != null && entry.generation == generation && entry.absent()) {
                retryLater(entry, answer, after);
            }
        }
        after.forEach(Runnable::run);
    }
}
