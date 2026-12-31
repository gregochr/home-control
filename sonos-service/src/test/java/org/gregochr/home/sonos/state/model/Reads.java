package org.gregochr.home.sonos.state.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.gregochr.home.sonos.upnp.link.LinkTimings;

/** A full read, from its start to what it restores. */
final class Reads {

    static final String BACKLOG_APPLIED_NOT_ARRIVED = "BACKLOG read-marked-by-applied-not-arrived";

    private record Waiting(Oracle.Source source, int player, long startStamp) {
    }

    private final Oracle oracle;
    private final LongClock now;
    private final List<Waiting> waiting = new ArrayList<>();
    private final Set<Integer> namedWhileUnusable = new java.util.HashSet<>();

    Reads(Oracle oracle, LongClock now) {
        this.oracle = oracle;
        this.now = now;
    }

    void namedWhileUnusable(int player) {
        namedWhileUnusable.add(player);
    }

    Oracle.Read start(Oracle.Key key) {
        Oracle.Source source = oracle.source(key.svc(), key.player());
        source.inFlight++;
        Oracle.Verdict live = liveFor(key);
        Oracle.Read read = new Oracle.Read(key, oracle.stamp(), live, oracle.delivered.getOrDefault(key, 0L),
            oracle.anchor(key.svc()));
        if (!Oracle.household(key.svc())) {
            read.applied = oracle.appliedEvents.applyAsLong(key);
        }
        return read;
    }

    private Oracle.Verdict liveFor(Oracle.Key key) {
        return Oracle.household(key.svc()) ? oracle.liveHousehold(key.svc()) : oracle.live(key);
    }

    /**
     * The read is answered. "A successful read begun after the loss, with the subscription live before and after it."
     * A failed read of the topology or the favourites is itself a loss.
     */
    void ends(Oracle.Read read, boolean ok, World.Event said) {
        Oracle.Source source = oracle.source(read.key.svc(), read.key.player());
        source.inFlight--;
        source.lastReadNanos = now.nanos();
        oracle.note.accept("model: read end " + source.name + " ok=" + ok + " atStart=" + read.liveAtStart.label()
            + " offline=" + oracle.offline + (Oracle.household(read.key.svc()) ? " asked=p" + read.key.player()
                + " anchor=p" + oracle.anchor(read.key.svc()) : ""));
        if (ok) {
            source.seenAt = Math.max(source.seenAt, read.startStamp);
            answered(read, source, said);
        } else {
            failed(read, source);
        }
    }

    private void failed(Oracle.Read read, Oracle.Source source) {
        source.failures++;
        // ruled: "A FAILED read of a household source is a loss, always, whoever was asked and whatever became of
        // them" with eventing off. With it on, "another player's failed read says nothing once a new anchor's own
        // live subscription tells it", and its own first read has succeeded
        if (Oracle.household(read.key.svc()) && !read.search && !(oracle.eventing && toldElsewhere(read.key))) {
            oracle.lose(source, "read failed");
        }
    }

    /** Whether an anchor other than the one asked tells the source on a subscription of its own, read once. */
    private boolean toldElsewhere(Oracle.Key asked) {
        Integer anchor = oracle.anchor(asked.svc());
        // an anchor that is offline or refusing tells nothing: "on the anchor's subscription ... offline, refusing"
        if (anchor == null || anchor == asked.player() || oracle.offline.contains(anchor)
                || oracle.refusing.contains(anchor)) {
            return false;
        }
        Oracle.Key key = new Oracle.Key(anchor, asked.svc());
        Oracle.Sub sub = oracle.subs.get(key);
        return sub != null && sub.readOk && oracle.live(key).label() == Oracle.Label.KNOWN;
    }

    /** The one order: the event arrived before the read began, and still waits to be applied as the read ends. */
    private boolean olderEventOverRead(Oracle.Read read) {
        return !Oracle.household(read.key.svc()) && oracle.eventsWaiting.test(read.key)
            && oracle.delivered.getOrDefault(read.key, 0L) == read.delivered;
    }

    /** How an event overtook this read of a player's own source, or null where none did. */
    private String overtaken(Oracle.Read read) {
        if (Oracle.household(read.key.svc())) {
            return null;
        }
        if (oracle.delivered.getOrDefault(read.key, 0L) != read.delivered) {
            return "read overtaken by an event";
        }
        return oracle.appliedEvents.applyAsLong(read.key) == read.applied ? null
            : "read overtaken by an event that had arrived before it and was applied during it";
    }

    private void answered(Oracle.Read read, Oracle.Source source, World.Event said) {
        noteAnswer(read, source);
        String overtaken = overtaken(read);
        if (overtaken != null) {
            doubt(source, overtaken);
            return;
        }
        if (olderEventOverRead(read)) {
            // docs/BACKLOG.md, "A read is marked by what has been applied": the service applies the read and then
            // the older event on top, so it holds the event's word and has seen the player move on and back
            doubt(source, BACKLOG_APPLIED_NOT_ARRIVED);
            if (said != null && read.key.svc() == Oracle.Svc.AV) {
                oracle.media.olderOnTop(read.key.player(), said.uri());
            }
            return;
        }
        if (read.key.svc() == Oracle.Svc.AV) {
            oracle.media.loaded(read.key.player(), said);
        }
        // ADR-0045: "With eventing switched off the periodic read is the source". Whether another successful read
        // of the grouping restores it, the table's own "a read begun after the loss" and that sentence differ on
        if (another(read)) {
            doubt(source, "a read that is not the periodic one");
            return;
        }
        // "no read of the grouping restores it while that lasts"
        if (Oracle.household(read.key.svc()) && !oracle.players.somebodyToRead()) {
            return;
        }
        restoreBySubscription(read, source);
    }

    private boolean another(Oracle.Read read) {
        return !oracle.eventing && read.key.svc() == Oracle.Svc.ZGT && !read.periodic;
    }

    private void noteAnswer(Oracle.Read read, Oracle.Source source) {
        // ruled: "A successful topology read that isn't the source's own ... need not restore", but the source's
        // own stays due within its bound, so what is owed is left as it was
        if (!another(read)) {
            source.failures = 0;
        }
        Oracle.Sub own = oracle.subs.get(read.key);
        if (Oracle.household(read.key.svc()) && own != null) {
            own.readOk = true;
        }
        if (read.key.svc() == Oracle.Svc.CD) {
            oracle.favouritesRead = true;
        }
    }

    private static void doubt(Oracle.Source source, String why) {
        if (!source.heard()) {
            source.doubt = why;
            source.doubtUntil = Long.MAX_VALUE;
        }
    }

    private void restoreBySubscription(Oracle.Read read, Oracle.Source source) {
        // no subscription to be live: "restored by a read begun after that", whatever was thought of the player
        if (!oracle.eventing) {
            restoreIfUsable(source, read);
            return;
        }
        // the grouping and the favourites are "as AVTransport, on the anchor's subscription", which is lost when the
        // anchor is "offline, refusing, asleep or gone": a read from another player then has no live subscription
        Integer told = Oracle.household(read.key.svc()) ? oracle.anchor(read.key.svc()) : null;
        if (told != null && (oracle.offline.contains(told) || oracle.refusing.contains(told))) {
            return;
        }
        Oracle.Verdict after = liveFor(read.key);
        if (sureThroughout(read, after)) {
            restoreIfUsable(source, read);
        } else if (!source.heard() && read.liveAtStart.label() != Oracle.Label.UNKNOWN
            && after.label() != Oracle.Label.UNKNOWN) {
            untilFirstEvent(read, source);
        }
    }

    private boolean sureThroughout(Oracle.Read read, Oracle.Verdict after) {
        return read.liveAtStart.label() == Oracle.Label.KNOWN && after.label() == Oracle.Label.KNOWN
            && (!Oracle.household(read.key.svc())
                || java.util.Objects.equals(read.anchor, oracle.anchor(read.key.svc())));
    }

    private void untilFirstEvent(Oracle.Read read, Oracle.Source source) {
        source.doubt = "read while the subscription was not yet sure";
        // no longer than the wait for the grant's first event: by then it has spoken or is silent
        Integer owner = Oracle.household(read.key.svc()) ? oracle.anchor(read.key.svc())
            : Integer.valueOf(read.key.player());
        Oracle.Sub waited = owner == null ? null : oracle.subs.get(new Oracle.Key(owner, read.key.svc()));
        source.doubtUntil = (waited == null ? now.nanos() : waited.grantedAt)
            + LinkTimings.production().initialEventWait().toNanos();
    }

    // "with events on or off, a read restores a player's own source only if the player is usable once the answers
    // are in". A read ends here before the service has taken its answers in: one of a player said unusable waits for
    // the answers, which make it usable (a status told) or do not (the step ends).
    private void restoreIfUsable(Oracle.Source source, Oracle.Read read) {
        if (Oracle.household(read.key.svc()) || oracle.players.usable(read.key.player())) {
            oracle.restore(source, read.startStamp);
        } else {
            waiting.add(new Waiting(source, read.key.player(), read.startStamp));
        }
    }

    /** The answers of every read ended so far are in. */
    void answersAreIn() {
        waiting.forEach(read -> {
            if (oracle.players.usable(read.player())) {
                oracle.restore(read.source(), read.startStamp());
            }
        });
        waiting.clear();
        namedWhileUnusable.stream().filter(oracle.players::usable).forEach(oracle.originRaced::add);
        // a lane holds its events while a full read of the player is out: those are not yet applied
        namedWhileUnusable.removeIf(player -> oracle.players.usable(player)
            || oracle.source(Oracle.Svc.AV, player).inFlight == 0 && !oracle.offline.contains(player));
    }

    /** A player has become usable: what waited for that is restored. */
    void restoreWaiting(int player) {
        if (oracle.players.usable(player) && waiting.stream().anyMatch(read -> read.player() == player)) {
            List<Waiting> mine = waiting.stream().filter(read -> read.player() == player).toList();
            waiting.removeAll(mine);
            mine.forEach(read -> oracle.restore(read.source(), read.startStamp()));
        }
    }
}
