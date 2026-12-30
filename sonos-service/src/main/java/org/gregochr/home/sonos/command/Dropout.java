package org.gregochr.home.sonos.command;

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

    /** Whether the room was seen playing since its last spell. */
    static boolean playedSinceSpell(RoomChange room) {
        return since(room.playedAt, room.spellAt);
    }

    /**
     * The room comes to lead, or takes the debt over: seen playing since its spell, as a member or before the debt was
     * its to answer for, it was seen moving, and no stop of it is the dropout's.
     */
    static void takesOver(RoomChange room) {
        if (playedSinceSpell(room)) {
            room.dropoutStop = room.now;
        }
    }

    /**
     * Whether a STOPPED stops something: the room was playing or opening, and this is no state told first. A new
     * leader's first word is a state, unless it was seen playing as a member since its spell.
     */
    static boolean stops(RoomChange room, RoomEvent.Seen what, Doing was, boolean first) {
        boolean changes = !first || !what.first() && playedSinceSpell(room);
        return (was == Doing.PLAYING || was == Doing.TRANSITIONING) && changes;
    }

    /** An heir takes over that the leader's one stop was used up. */
    static void inherit(RoomChange room, RoomFacts leader) {
        takesOver(room);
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

    private static boolean since(long moment, long spellAt) {
        return moment != RoomFacts.NEVER && spellAt != RoomFacts.NEVER && moment - spellAt > 0;
    }
}
