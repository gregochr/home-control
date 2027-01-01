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
    /**
     * Whose queue was named by an event that was still waiting as the player became usable: the service vouches for
     * the name if it is applied after that and does not if before, and which is the order of two steps of one moment.
     * Either, until a usable player names it or it is lost again.
     */
    final Set<Integer> originEither = new java.util.HashSet<>();

    /** Whether health has been told of a player: of one it has not, no read restores anything. */
    java.util.function.IntPredicate tracked = player -> true;

    Reads(Oracle oracle, LongClock now) {
        this.oracle = oracle;
        this.now = now;
    }

    /** When a player that was not usable last named its queue. */
    private final java.util.Map<Integer, Long> namedAt = new java.util.HashMap<>();

    void namedWhileUnusable(int player) {
        namedAt.put(player, now.nanos());
        namedWhileUnusable.add(player);
    }

    Oracle.Read start(Oracle.Key key) {
        Oracle.Source source = oracle.source(key.svc(), key.player());
        source.inFlight++;
        Verdict live = liveFor(key);
        Oracle.Read read = new Oracle.Read(key, oracle.stamp(), live, oracle.delivered.getOrDefault(key, 0L),
            oracle.anchor(key.svc()));
        if (!Oracle.household(key.svc())) {
            read.applied = oracle.appliedEvents.applyAsLong(key);
        }
        return read;
    }

    private Verdict liveFor(Oracle.Key key) {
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
            if (read.key.svc() == Oracle.Svc.CD) {
                // a list is shown whatever is known of its source
                oracle.twinHeld = oracle.answeredTwin.getAsBoolean();
            }
            source.seenAt = Math.max(source.seenAt, read.startStamp);
            answered(read, source, said);
        } else {
            failed(read, source);
        }
    }

    private void failed(Oracle.Read read, Oracle.Source source) {
        source.failures++;
        // ADR-0045: "Without eventing a read of the grouping or the favourites that was made and failed, by a command
        // or a periodic read, is a loss always". With it on, "another player's failed read says nothing once a new
        // anchor's own live subscription tells it". "A search's failed read says nothing", with eventing or without
        if (Oracle.household(read.key.svc()) && !read.search && (!oracle.eventing || !toldElsewhere(read.key))) {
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
        // one whose first event is still due is live as the table has it; should it stay silent, that is a loss then
        return sub != null && sub.readOk && oracle.live(key).label() != Oracle.Label.UNKNOWN;
    }

    /**
     * docs/BACKLOG.md: "A full read is discarded only if an event was applied while it ran". One that has only arrived
     * is applied after the read's answer, which is taken.
     */
    private void overtaken(Oracle.Read read, Oracle.Source source) {
        if (!appliedDuring(read) && oracle.eventsWaiting.test(read.key)) {
            olderOnTop(read, source);
        }
    }

    /**
     * The one order: the event arrived before the read began, and still waits to be applied as the read ends. An old
     * or duplicate one gives nothing when it is applied, so the read's answer stands.
     */
    private boolean olderEventOverRead(Oracle.Read read) {
        Oracle.Sub sub = oracle.subs.get(read.key);
        return !Oracle.household(read.key.svc()) && oracle.eventsWaiting.test(read.key)
            && (sub == null || !sub.passedOver)
            && oracle.delivered.getOrDefault(read.key, 0L) == read.delivered;
    }

    private void answered(Oracle.Read read, Oracle.Source source, World.Event said) {
        noteAnswer(read, source);
        oracle.arrivedUnderAnEndedLease(read.key);
        if (!Oracle.household(read.key.svc())
                && oracle.delivered.getOrDefault(read.key, 0L) != read.delivered) {
            overtaken(read, source);
            return;
        }
        if (appliedDuring(read)) {
            // the service drops such a read: whatever was lost stays so until the next one
            return;
        }
        if (olderEventOverRead(read)) {
            olderOnTop(read, source);
            return;
        }
        if (read.key.svc() == Oracle.Svc.AV) {
            oracle.media.loaded(read.key.player(), said);
        }
        // ADR-0045: "With eventing switched off the periodic read is the source". Whether another successful read
        // of the grouping restores it, the table's own "a read begun after the loss" and that sentence differ on
        if (another(read)) {
            doubtWhileLost(source, "a read that is not the periodic one");
            return;
        }
        // "no read of the grouping restores it while that lasts"
        if (Oracle.household(read.key.svc()) && !oracle.players.somebodyToRead()) {
            nobodyToRead(read, source);
            return;
        }
        restoreBySubscription(read, source);
    }

    /**
     * docs/BACKLOG.md, "A read is marked by what has been applied": the service applies the read and then the older
     * event on top, so it holds the event's word and has seen the player move on and back. The read vouches all the
     * same, begun after whatever was lost; the older event may show a gap the model counted on arrival, so for a
     * while either may be said.
     */
    private void olderOnTop(Oracle.Read read, Oracle.Source source) {
        boolean wasLost = !source.heard();
        restoreBySubscription(read, source);
        if (wasLost) {
            doubt(source, BACKLOG_APPLIED_NOT_ARRIVED);
        }
    }

    /** An event that arrived before the read began may be applied while it runs. */
    private boolean appliedDuring(Oracle.Read read) {
        return !Oracle.household(read.key.svc()) && oracle.appliedEvents.applyAsLong(read.key) != read.applied;
    }

    private boolean another(Oracle.Read read) {
        // "A topology read made for something else (a command, say) need not restore a lost grouping: the source's
        // own next read, due within that wait, does": a search's is such a read with eventing on as well
        return read.key.svc() == Oracle.Svc.ZGT && (read.search || !oracle.eventing && !read.periodic);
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

    private void doubtWhileLost(Oracle.Source source, String why) {
        if (!source.heard()) {
            doubt(source, why);
        }
    }

    /**
     * Either label, for a tick and a read at most: a doubt with no end would let a source the model holds as lost be
     * said known for good with neither verdict ever against it.
     */
    private void doubt(Oracle.Source source, String why) {
        source.doubt = why;
        source.doubtUntil = now.nanos() + Bound.TICK_AND_A_READ;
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
        Verdict after = liveFor(read.key);
        if (sureThroughout(read, after)) {
            restoreIfUsable(source, read);
        } else if (!source.heard() && read.liveAtStart.label() != Oracle.Label.UNKNOWN
            && after.label() != Oracle.Label.UNKNOWN) {
            untilFirstEvent(read, source);
        }
    }

    private void nobodyToRead(Oracle.Read read, Oracle.Source source) {
        // the table asks for "a player usable or not yet checked" once the read is answered, and this answer may
        // be what makes the player asked usable; with events, its subscription has to have been live throughout
        if (!oracle.eventing || liveThroughout(read)) {
            waiting.add(new Waiting(source, read.key.player(), read.startStamp));
        }
    }

    private boolean liveThroughout(Oracle.Read read) {
        return read.liveAtStart.label() == Oracle.Label.KNOWN && oracle.live(read.key).label() == Oracle.Label.KNOWN;
    }

    private boolean sureThroughout(Oracle.Read read, Verdict after) {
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
        if (Oracle.household(read.key.svc())
                || oracle.players.usable(read.key.player()) && tracked.test(read.key.player())) {
            oracle.restore(source, read.startStamp);
        } else {
            waiting.add(new Waiting(source, read.key.player(), read.startStamp));
        }
    }

    /** The answers of every read ended so far are in. */
    void answersAreIn() {
        waiting.forEach(read -> {
            if (oracle.players.usable(read.player()) && tracked.test(read.player())) {
                oracle.restore(read.source(), read.startStamp());
            }
        });
        waiting.clear();
        // a lane holds its events while a full read of the player is out: those are not yet applied
        namedWhileUnusable.removeIf(player -> oracle.players.usable(player)
            || oracle.source(Oracle.Svc.AV, player).inFlight == 0 && !oracle.offline.contains(player));
    }

    /** A player has become usable: what waited for that is restored. */
    void restoreWaiting(int player) {
        // a queue named by a player that was not usable: the status changes at once, so the name counts when the
        // event that gave it is still to be applied, or it all happens at one instant, where the order of the two
        // is not seen from here
        if (oracle.players.usable(player) && namedWhileUnusable.remove(player)
                && oracle.eventsWaiting.test(new Oracle.Key(player, Oracle.Svc.AV))
                || oracle.players.usable(player) && Long.valueOf(now.nanos()).equals(namedAt.remove(player))) {
            originEither.add(player);
        }
        if (oracle.players.usable(player) && waiting.stream().anyMatch(read -> read.player() == player)) {
            List<Waiting> mine = waiting.stream().filter(read -> read.player() == player).toList();
            waiting.removeAll(mine);
            mine.forEach(read -> oracle.restore(read.source(), read.startStamp()));
        }
    }
}
