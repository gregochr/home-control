package org.gregochr.home.sonos.command;

import java.time.Duration;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.gregochr.home.sonos.command.Restore.Observation;

/**
 * Whether a STOPPED may be the doing of the dropout a debt is owed for (W8, version 3 section 23): then it is nobody's,
 * and the room gets its music. Only for a room that has had a dropout of its own since the debt was made, and was not
 * seen to move there: once for each spell.
 */
final class Dropout {

    private Dropout() {
    }

    /** What any look shows. */
    static void looked(RoomChange room, Observation seen) {
        if (seen.doing() == Doing.PLAYING) {
            room.playedAt = room.now;
        }
    }

    /** Every report and read, held or not: opening on what our load was to replace. */
    static void opening(RoomChange room, Observation seen) {
        if (seen.doing() == Doing.TRANSITIONING && room.owed != null && seen.address() != null
                && seen.address().equals(room.owed.replaced())) {
            room.openingAt = room.now;
        }
    }

    /**
     * Whether the room was seen playing "since the spell" (sections 23.3 and 25.1): since the later of its own last
     * spell and the making of this debt, as a member that never dropped out itself has no spell of its own.
     */
    private static boolean playedSince(RoomChange room, Restore.Owed owed) {
        long made = owed == null ? RoomFacts.NEVER : owed.madeAt();
        return since(room.playedAt, Math.max(room.spellAt, made));
    }

    /**
     * The room comes to lead: seen playing since its spell, as a member or before the debt was its to answer for, it
     * was seen moving, and no stop of it is the dropout's.
     */
    static void takesOver(RoomChange room) {
        if (playedSince(room, room.owed)) {
            room.dropoutStop = room.now;
        }
    }

    /**
     * Whether a STOPPED stops something: the room was playing or opening, and this is no state told first.
     */
    static boolean stops(RoomChange room, RoomEvent.Seen what, Doing was, boolean first) {
        return (was == Doing.PLAYING || was == Doing.TRANSITIONING) && changes(room, what, first);
    }

    /**
     * Whether a STOPPED or PAUSED may be a change: a new subscription's first report never is, and a new leader's
     * first word is a state, unless it was seen playing as a member "since the spell".
     */
    static boolean changes(RoomChange room, RoomEvent.Seen what, boolean first) {
        return !first || !what.first() && playedSince(room, room.owed);
    }

    /** An heir takes over that the leader's one stop was used up, and counts "since" by the leader's debt. */
    static void inherit(RoomChange room, RoomFacts leader) {
        if (playedSince(room, leader.owed())) {
            room.dropoutStop = room.now;
        }
        if (since(leader.dropoutStop(), leader.spellAt())) {
            room.dropoutStop = room.now;
        }
    }

    /**
     * Whether this STOPPED is the dropout's own; where something is stopped by it, that uses it up. Not where audio to
     * a listener connected since shows movement. While a call of ours to where it stopped may still land, it may be
     * that, and nothing is used up by it.
     */
    static boolean own(RoomChange room, Observation seen, Evidence counted, boolean stopping) {
        boolean again = stopping && !room.unanswered.containsKey(seen.address())
            && since(room.dropoutStop, room.spellAt);
        boolean own = !again && !seen.address().equals(room.elsewhere)
            && room.spellAt != RoomFacts.NEVER && room.spellAt - room.owed.madeAt() >= 0
            && !(counted.joinedSent() && counted.connectedSent());
        if (own && stopping) {
            room.dropoutStop = room.now;
        }
        return own;
    }

    /** Section 20 (ii), a trial: back opening what our load was to replace, then stopped, early, once per spell. */
    static boolean openingFailed(RoomChange room, RoomEvent.Seen what) {
        Restore.Owed owed = room.owed;
        Observation seen = what.seen();
        if (owed == null || owed.restored() || owed.load() == 0 || seen.doing() != Doing.STOPPED
                || room.openingAt == RoomFacts.NEVER || room.openingAt - room.spellAt <= 0
                || seen.address() == null || !seen.address().equals(owed.replaced())
                || room.spellAt == RoomFacts.NEVER || room.wordAt - room.spellAt < 0
                || room.now - room.wordAt > OPENING_STOP) {
            return false;
        }
        boolean coming = seen.anyRelay() && what.heard().joinedSent() && what.heard().connectedSent()
            || playedSince(room, owed);
        boolean used = since(room.dropoutStop, room.spellAt);
        if (coming || used) {
            return false;
        }
        room.dropoutStop = room.now | 1;
        return true;
    }

    static final long OPENING_STOP = Duration.ofSeconds(30).toNanos();

    private static boolean since(long moment, long from) {
        return moment != RoomFacts.NEVER && from != RoomFacts.NEVER && moment - from > 0;
    }
}
