package org.gregochr.home.sonos.state.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.sonos.upnp.link.LinkTimings;

/** A NOTIFY at the service's listener: what it gives, what a gap in the count loses, what a first event restores. */
final class Notifies {

    private final Oracle oracle;
    /** NOTIFYs that reached the service before the grant of their SID did. */
    private final Map<String, List<Runnable>> early = new HashMap<>();
    /** The sources with a gap taken in that the service may not yet have applied. */
    private final Set<Oracle.Key> gapWaiting = new HashSet<>();

    Notifies(Oracle oracle) {
        this.oracle = oracle;
    }

    void replay(String sid) {
        List<Runnable> waiting = early.remove(sid);
        if (waiting != null) {
            waiting.forEach(Runnable::run);
        }
    }

    /** A NOTIFY reached the service's listener. */
    void notified(Oracle.Key key, String token, String sid, long seq, World.Event event) {
        Oracle.Sub sub = oracle.subs.get(key);
        if (sub == null || !sub.token.equals(token) || !sub.sid.equals(sid)) {
            unplaced(key, sid, event, () -> notified(key, token, sid, seq, event));
            return;
        }
        sub.heard = true;
        if (key.svc() == Oracle.Svc.AV) {
            oracle.media.unplacedFromNothing.remove(key.player());
        }
        oracle.media.answered(key.player(), event.uri());
        sub.toldMeanwhile |= sub.jumped;
        // a gap still waiting in the lane is counted only as it is applied: what arrives behind it arrived before
        // that loss, and "does not say where a queue was filled from" (EventProcessor: losses == event.losses())
        boolean behind = gapWaiting.contains(key) && oracle.eventsWaiting.test(key);
        if (!behind) {
            gapWaiting.remove(key);
        }
        if (passedOver(sub, seq)) {
            return;
        }
        // "a later event" (ADR-0045): the service drops a duplicate or an old one before it looks at the lease
        boolean lapsed = oracle.arrivedUnderAnEndedLease(key);
        if (taken(key, sub, seq, event)) {
            if (key.svc() == Oracle.Svc.AV) {
                media(key, event, behind, lapsed);
            }
            if (seq == 0) {
                firstEvent(key);
            }
        }
    }

    private void media(Oracle.Key key, World.Event event, boolean behind, boolean lapsed) {
        boolean originLost = oracle.originLost.contains(key.player());
        transport(key, event);
        // under an ended lease the event's own name of the queue's source does not end the loss
        if (behind && originLost || lapsed) {
            oracle.originLost.add(key.player());
        }
    }

    /** For a subscription the model does not hold: kept until it does. */
    private void unplaced(Oracle.Key key, String sid, World.Event event, Runnable again) {
        early.computeIfAbsent(sid, s -> new ArrayList<>()).add(again);
        if (key.svc() == Oracle.Svc.AV && "".equals(event.enqueued())) {
            oracle.media.unplacedFromNothing.add(key.player());
        }
    }

    /** Whether the event is a duplicate or an old one, which the service drops. */
    private static boolean passedOver(Oracle.Sub sub, long seq) {
        long ahead = seq - (sub.nextSeq - 1) & (1L << 32) - 1;
        // before any has been taken there is nothing for one to be older than
        boolean old = gap(sub, seq) && sub.nextSeq != 0 && (ahead == 0 || ahead >= 1L << 31);
        if (old) {
            sub.passedOver = true;
        }
        return old;
    }

    /** The count goes from its last number on to 1: "a wrap, a duplicate or an old one is none" of a gap. */
    private static boolean gap(Oracle.Sub sub, long seq) {
        return seq != (sub.nextSeq == 1L << 32 ? 1 : sub.nextSeq);
    }

    /** Whether the event gives anything: the count is kept, and a gap or an unreadable one is a loss. */
    private boolean taken(Oracle.Key key, Oracle.Sub sub, long seq, World.Event event) {
        boolean gap = gap(sub, seq);
        sub.nextSeq = seq + 1;
        sub.passedOver = false;
        oracle.delivered.merge(key, 1L, Long::sum);
        if (gap || event.garbled()) {
            gapWaiting.add(key);
            oracle.lose(key, gap ? "SEQ gap" : "unreadable NOTIFY");
            // what an event after a gap does say is shown all the same, where a queue was filled from included
            if (!event.garbled() && event.enqueued() != null && key.svc() == Oracle.Svc.AV) {
                oracle.media.named(key.player(), event.enqueued());
            }
            return false;
        }
        return true;
    }

    /**
     * ADR-0045: any event of a player that is not usable gives its values and vouches for nothing, the queue's source
     * included: that waits for the next event a usable player names it by.
     */
    private void transport(Oracle.Key key, World.Event event) {
        if (oracle.players.usable(key.player())) {
            oracle.media.loaded(key.player(), event);
            return;
        }
        if (event.uri() != null) {
            oracle.media.heard(key.player(), event.uri());
        }
        if (event.enqueued() != null) {
            oracle.reads.namedWhileUnusable(key.player());
            // its value is taken all the same, and nothing is vouched for by it
            if (oracle.media.named(key.player(), event.enqueued())) {
                oracle.originLost.add(key.player());
            }
        }
    }

    /**
     * "The first event of a new subscription (SEQ 0) that arrived after the loss; not an ordinary event". A first
     * event of a player that is not usable gives its values and restores nothing.
     */
    private void firstEvent(Oracle.Key key) {
        boolean own = key.svc() == Oracle.Svc.AV || key.svc() == Oracle.Svc.RC;
        if (own && !oracle.players.usable(key.player())) {
            // the event waits its turn in the service: the player may be back by the time it is taken
            Oracle.Source source = oracle.source(key.svc(), key.player());
            source.doubt = "a first event of a player not usable as it arrived";
            source.doubtUntil = oracle.now.getAsLong() + LinkTimings.production().initialEventWait().toNanos();
        }
        if (own && oracle.live(key).label() == Oracle.Label.KNOWN && oracle.players.usable(key.player())) {
            oracle.restore(oracle.source(key.svc(), key.player()), oracle.stamp());
        }
    }
}
