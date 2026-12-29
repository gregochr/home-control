package org.gregochr.home.sonos.command;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.Restore.Observation;
import org.gregochr.home.sonos.command.Restore.Owed;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.gregochr.home.sonos.command.RoomFacts.Sent;

/** What a {@link RoomChange} makes of what a room is owed. */
final class RoomDebts {

    private final RoomChange room;

    RoomDebts(RoomChange room) {
        this.room = room;
    }

    /** Whether a new event starts the debt's age again: it has sounded since it was made. */
    private boolean soundedSinceMade() {
        return room.heardAt != RoomFacts.NEVER && room.heardAt - room.owed.madeAt() >= 0;
    }

    /** What is counted from the debt's {@code from} starts again. */
    private void since() {
        room.playedThere = false;
        room.playedElsewhere = false;
        room.followsSince = RoomFacts.NEVER;
    }

    /** Only a silence that reached the speaker keeps a cause from making a debt. */
    private boolean silenced() {
        return room.wish.last() == Last.SILENCE && room.wish.reached();
    }

    private void ended() {
        room.owed = null;
        room.restoreUntil = RoomFacts.NEVER;
    }

    private long dueNoEarlier(long due) {
        return room.restoreUntil != RoomFacts.NEVER && room.restoreUntil - due > 0 ? room.restoreUntil : due;
    }

    /** What the send may change, kept so that one that never arrived gives it all back. */
    private void keepBefore(long load) {
        room.before = new RoomFacts.Before(load, room.owed, room.wish, room.playedThere, room.playedElsewhere,
            room.followsSince, room.restoreUntil, room.now);
    }

    private void sent(String key, String address, Loaded loaded) {
        room.loads.put(room.number, new Sent(room.number, key, address, loaded, false));
        room.loadedAt = room.now;
        room.lastKey = key;
        room.kept = null;
    }

    /** What the service and the relay say of a room's debt. */
    void apply(RoomEvent what) {
        switch (what) {
            case RoomEvent.LoadSent load -> load(load);
            case RoomEvent.Answered answer -> answered(answer);
            case RoomEvent.PlainPlay play -> plainPlay(play);
            case RoomEvent.OtherPlayed _ -> otherPlayed();
            case RoomEvent.Judged verdict -> judged(verdict);
            case RoomEvent.Offline offline -> offline(offline);
            default -> applyEnd(what);
        }
    }

    private void applyEnd(RoomEvent what) {
        switch (what) {
            case RoomEvent.Closing shut -> closing(shut);
            case RoomEvent.Left left -> left(left);
            case RoomEvent.Restoring going -> restoring(going.debt());
            default -> throw new IllegalStateException("not of one room: " + what);
        }
    }

    private void load(RoomEvent.LoadSent load) {
        boolean own = load.by() == RoomEvent.By.RESTORE && room.owed != null;
        if (own && room.before != null && room.before.load() == 0) {
            // The restore told it was going: what was before that stands.
            room.before = room.before.sentAs(room.number, room.now);
        } else {
            keepBefore(room.number);
        }
        room.owed = own ? restoreOf(room.owed, load) : loadOf(load);
        room.restoreUntil = own ? room.owed.due() : RoomFacts.NEVER;
        sent(load.key(), load.address(), load.loaded());
        since();
    }

    /** A restore keeps the debt's age and cause, counts a try and waits longer. */
    private Owed restoreOf(Owed was, RoomEvent.LoadSent load) {
        int tries = was.tries() + 1;
        return new Owed(was.number(), room.number, load.key(), was.cause(), was.madeAt(), room.now,
            room.now + Restore.waitAfter(tries).toNanos(), tries, load.loaded(), Delivery.UNSURE, was.by(),
            was.pressAt(), load.replacedPlaying(), load.address(), load.replaced(), was.restored());
    }

    /** A load that is no restore of a debt is a new one. */
    private Owed loadOf(RoomEvent.LoadSent load) {
        return new Owed(room.at.seq(), room.number, load.key(), Cause.LOADED, room.now, room.now,
            RoomFacts.firstDue(Cause.LOADED, load.loaded(), room.now), 0, load.loaded(), Delivery.UNSURE, load.by(),
            load.pressedAt(), load.replacedPlaying(), load.address(), load.replaced(), false);
    }

    private void answered(RoomEvent.Answered answer) {
        Sent sent = room.loads.remove(answer.load());
        if (sent == null) {
            // Answered already, or never sent: it changes nothing.
            return;
        }
        noteUnanswered(sent, answer.how());
        if (room.owed != null && room.owed.load() == answer.load()) {
            answeredDebt(answer);
        }
    }

    /** An address sent without an answer may yet land, unless it has been seen playing there. */
    private void noteUnanswered(Sent sent, Delivery how) {
        if (how == Delivery.UNSURE && !sent.arrived()) {
            room.unanswered.put(sent.address(), sent);
        } else if (how == Delivery.ANSWERED) {
            room.unanswered.remove(sent.address());
        }
    }

    private void answeredDebt(RoomEvent.Answered answer) {
        if (answer.how() == null) {
            giveBack(answer.load());
            return;
        }
        room.owed = room.owed.answered(answer.how());
        if (answer.how() == Delivery.ANSWERED && !answer.failed() && room.owed.tries() > 0) {
            room.owed = room.owed.restoreAnswered();
            // From here a stop is someone's only once it has been seen moving since this answer.
            room.said = null;
        }
        if (answer.failed()) {
            room.owed = room.owed.dueAt(room.now);
            room.restoreUntil = RoomFacts.NEVER;
        }
    }

    /** A send that certainly never arrived: the whole of what it changed is as it was. */
    private void giveBack(long load) {
        RoomFacts.Before was = room.before;
        if (was == null || was.load() != load) {
            return;
        }
        room.owed = was.owed();
        room.playedThere = was.playedThere();
        room.playedElsewhere = was.playedElsewhere();
        room.followsSince = was.followsSince();
        room.restoreUntil = was.restoreUntil();
        // What a person or a press has done since the send stands.
        if (room.wish.act() == null) {
            room.wish = room.wish.withAct(was.wish().act());
        }
        if (room.wish.pressedAt() == was.wish().pressedAt()) {
            room.wish = new Wish(room.wish.press(), room.wish.act(), room.wish.musicPressedAt(), was.wish().undone());
        }
        room.before = null;
    }

    private void plainPlay(RoomEvent.PlainPlay play) {
        if (play.loaded() != Loaded.RELAY && (room.owed == null || !room.owed.key().equals(play.key()))) {
            return;
        }
        keepBefore(room.number);
        room.owed = new Owed(room.at.seq(), room.number, play.key(), Cause.PRESSED, room.now, room.now,
            RoomFacts.firstDue(Cause.PRESSED, play.loaded(), room.now), 0, play.loaded(), Delivery.ANSWERED,
            RoomEvent.By.PRESS, play.pressedAt(), false, play.address(), null, false);
        room.restoreUntil = RoomFacts.NEVER;
        sent(play.key(), play.address(), play.loaded());
        since();
    }

    private void otherPlayed() {
        ended();
        room.kept = null;
        room.before = null;
    }

    /** An address sent without an answer, found stopped on the speaker: the load has landed. */
    boolean landed(Observation seen) {
        if (seen.doing() != Doing.STOPPED) {
            return false;
        }
        Sent sent = room.unanswered.remove(seen.address());
        if (sent == null) {
            return false;
        }
        Owed was = room.owed;
        // The open debt's own load keeps the debt whole; another's makes a new one of what was loaded last.
        room.owed = was != null && was.address().equals(sent.address()) ? was.landed(room.now) : landedAsNew(sent);
        since();
        return true;
    }

    private Owed landedAsNew(Sent sent) {
        long due = dueNoEarlier(RoomFacts.firstDue(Cause.LOADED, sent.loaded(), room.now));
        return new Owed(room.at.seq(), sent.load(), room.lastKey, Cause.LOADED, room.now, room.now, due, 0,
            sent.loaded(), Delivery.ANSWERED, null, RoomFacts.NEVER, false, sent.address(), null, false);
    }

    private void judged(RoomEvent.Judged verdict) {
        Long last = room.judged.get(verdict.cause());
        // Something older than what the open debt counts from, or judged already.
        if (last != null && last == room.number || room.owed != null && verdict.since() - room.owed.from() < 0) {
            return;
        }
        if (silenced() || room.facts().resigned()) {
            return;
        }
        room.judged.put(verdict.cause(), room.number);
        Cause cause = verdict.cause();
        long due = dueNoEarlier(RoomFacts.firstDue(cause, verdict.loaded(), verdict.since()));
        if (room.owed == null || soundedSinceMade()) {
            room.owed = fresh(verdict.key(), cause, verdict.since(), due, verdict.loaded(), verdict.address());
        } else {
            room.owed = room.owed.because(cause, verdict.since(), due);
        }
        since();
    }

    /** A debt of a cause with no load of ours, made now and counted from {@code from}. */
    private Owed fresh(String key, Cause cause, long from, long due, Loaded loaded, String address) {
        room.restoreUntil = RoomFacts.NEVER;
        room.kept = null;
        return new Owed(room.at.seq(), 0, key, cause, room.now, from, due, 0, loaded, Delivery.ANSWERED, null,
            RoomFacts.NEVER, false, address, null, false);
    }

    private void offline(RoomEvent.Offline offline) {
        boolean ours = offline.address() != null
            && (offline.doing() == Doing.PLAYING || offline.doing() == Doing.TRANSITIONING);
        if (ours && !silenced() && !room.facts().resigned()) {
            if (room.owed == null || soundedSinceMade()) {
                room.owed = fresh(offline.key(), Cause.OUT_OF_REACH, room.now, room.now + Restore.OWED_FOR,
                    offline.loaded(), offline.address());
            } else {
                room.owed = room.owed.because(Cause.OUT_OF_REACH, room.now, room.now + Restore.OWED_FOR);
            }
            since();
        }
        room.awaitingWord = true;
    }

    /** The first word after a spell: an out of reach debt counts from it. */
    void firstWord() {
        if (room.owed != null && room.owed.cause() == Cause.OUT_OF_REACH) {
            room.owed = room.owed.because(Cause.OUT_OF_REACH, room.now,
                dueNoEarlier(RoomFacts.firstDue(Cause.OUT_OF_REACH, room.owed.loaded(), room.now)));
            since();
        }
    }

    private void closing(RoomEvent.Closing shut) {
        room.closing = true;
        boolean sounding = shut.address() != null && (room.said == Doing.PLAYING || room.said == Doing.TRANSITIONING);
        if (room.owed == null && sounding && room.wish.last() != Last.SILENCE) {
            room.owed = fresh(shut.key(), Cause.HANDED_BACK, room.now, room.now, shut.loaded(), shut.address());
            since();
        }
    }

    private void left(RoomEvent.Left left) {
        if (room.owed == null || room.owed.number() != left.debt()) {
            return;
        }
        if (left.why() == Restore.Why.CHOSEN_ELSE) {
            room.kept = new RoomFacts.Kept(room.owed, room.now + Restore.SETTLE);
        }
        ended();
        if (left.why() == Restore.Why.PAID) {
            room.heardAt = room.now;
        }
        if (left.why().resigns()) {
            room.resignedAt = room.now;
        }
        // A silence dated from before the read: a press made since is later.
        if (left.why().silences()) {
            Wish.Kind kind = left.why() == Restore.Why.PAUSED ? Wish.Kind.PAUSE : Wish.Kind.STOP;
            if (room.wish.act() == null || room.wish.act().at() - left.readAt() < 0) {
                room.wish = room.wish.did(kind, left.readAt());
            }
        }
    }

    /** A restore is going out: for a room seen stopped since the press, the one stop to undo is used up. */
    void restoring(long debt) {
        if (room.owed == null || room.owed.number() != debt) {
            return;
        }
        keepBefore(0);
        boolean quick = room.facts().quickStop();
        if (room.wish.press() != null && room.stoppedAt != RoomFacts.NEVER
                && room.stoppedAt - room.wish.press().at() >= 0) {
            room.wish = room.wish.usedUp();
        }
        // Only the stop being undone goes: a silence that arrived meanwhile stands.
        if (quick) {
            room.wish = room.wish.withoutAct();
        }
    }

    /** The debt, and the intents, of the room that led this music before: the later intent wins. */
    void inherit(RoomFacts from) {
        long mine = room.wish.since();
        long theirs = from.wish().since();
        boolean ownPressWins = room.wish.press() != null && room.wish.pressedAt() - theirs > 0;
        if (!ownPressWins) {
            room.wish = theirs - mine > 0 || room.wish.press() == null ? room.wish.merged(from.wish()) : room.wish;
        }
        room.heardAt = Math.max(room.heardAt, from.heardAt());
        room.said = from.said();
        room.settled = from.settled();
        from.judged().forEach((cause, number) -> room.judged.merge(cause, number, Math::max));
        take(from, ownPressWins);
    }

    private void take(RoomFacts from, boolean ownPressWins) {
        Owed handed = from.owed();
        if (handed == null && from.kept() != null && from.kept().until() - room.now >= 0) {
            handed = from.kept().owed();
        }
        if (handed == null || room.owed != null && (ownPressWins || !room.owed.key().equals(handed.key()))) {
            return;
        }
        room.owed = room.owed == null ? handed
            : handed.aged(Math.min(handed.madeAt(), room.owed.madeAt()), Math.max(handed.tries(), room.owed.tries()));
        room.restoreUntil = from.restoreUntil();
        room.unanswered.putAll(from.unanswered());
        room.loads.putAll(from.loads());
        room.lastKey = from.lastKey();
    }
}
