package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.List;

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
        room.elsewhere = null;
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

    private void sent(String key, String address, Loaded loaded, String replaced, boolean playing,
            boolean restore, long pressed) {
        boolean stood = room.said == Doing.STOPPED && address.equals(room.address);
        boolean playedThere = playing && address.equals(replaced)
            || room.said == Doing.PLAYING && address.equals(room.address);
        room.news = room.news.sent(address, replaced, room.address, playedThere, room.now, seenMoving(), pressed);
        room.loads.put(room.number, new Sent(room.number, key, address, loaded, false, room.now, restore, stood));
        room.loadedAt = room.now;
        room.lastKey = key;
        room.kept = null;
    }

    /** When the room was last seen moving, or NEVER where nothing has been since a spell or a pause of ours. */
    private long seenMoving() {
        long since = Math.max(room.spellAt, room.news.paused());
        return since == RoomFacts.NEVER || room.movedAt - since > 0 ? room.movedAt : RoomFacts.NEVER;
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
            default -> throw new IllegalStateException("not of one room: " + what);
        }
    }

    private void load(RoomEvent.LoadSent load) {
        boolean restore = load.by() == RoomEvent.By.RESTORE;
        boolean own = restore && openWhen(load.readAt());
        if (own) {
            useUpTheStop();
            room.owed = restoreOf(room.owed, load);
            room.restoreUntil = room.owed.due();
        } else if (!restore) {
            room.owed = loadOf(load);
            room.restoreUntil = RoomFacts.NEVER;
        }
        // A restore of a debt that has gone or moved on is still a load of ours, on its way to the speaker.
        News before = room.news;
        sent(load.key(), load.address(), load.loaded(), load.replaced(), load.replacedPlaying(), restore,
            load.by() == RoomEvent.By.PRESS ? load.pressedAt() : RoomFacts.NEVER);
        if (load.replacedNothing()) {
            room.news = before;
        }
        if (own || !restore) {
            since();
        }
    }

    /**
     * Whether the debt open now is the one a read that began at {@code readAt} saw: by when it was made or last
     * renewed, not by its number, which a late event that comes to be the one that made it changes.
     */
    private boolean openWhen(long readAt) {
        return room.owed != null && room.openedAt - readAt <= 0;
    }

    /** A restore goes out: for a room seen stopped since the press, the one stop to undo is used up. */
    private void useUpTheStop() {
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

    /** A restore keeps the debt's age and cause, counts a try and waits longer. */
    private Owed restoreOf(Owed was, RoomEvent.LoadSent load) {
        List<Long> tried = new ArrayList<>(was.tried());
        tried.add(room.now);
        long due = room.now + Restore.waitAfter(tried.size()).toNanos();
        if (load.replacedNothing()) {
            // The speaker refused the address: a try, and everything about what it holds is as it was.
            return new Owed(was.number(), room.number, load.key(), was.cause(), was.madeAt(), room.now, due,
                List.copyOf(tried), was.loaded(), was.delivery(), was.by(), was.pressAt(), was.replacedPlaying(),
                was.address(), was.replaced(), was.restored());
        }
        return new Owed(was.number(), room.number, load.key(), was.cause(), was.madeAt(), room.now,
            due, List.copyOf(tried), load.loaded(),
            Delivery.UNSURE, was.by(),
            was.pressAt(), load.replacedPlaying(), load.address(), load.replaced(), was.restored());
    }

    /** A load that is no restore of a debt is a new one. */
    private Owed loadOf(RoomEvent.LoadSent load) {
        return new Owed(room.at.seq(), room.number, load.key(), Cause.LOADED, room.now, room.now,
            RoomFacts.firstDue(Cause.LOADED, load.loaded(), room.now), List.of(), load.loaded(), Delivery.UNSURE,
            load.by(),
            load.pressedAt(), load.replacedPlaying(), load.address(), load.replaced(), false);
    }

    private void answered(RoomEvent.Answered answer) {
        Sent sent = room.loads.remove(answer.load());
        if (sent == null) {
            // Answered already, or never sent: it changes nothing.
            return;
        }
        noteUnanswered(sent, answer.how());
        // One that never arrived was taken out before this; told too late for that, it stands as sent.
        if (answer.how() != null && room.owed != null && room.owed.load() == answer.load()) {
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

    void answeredDebt(RoomEvent.Answered answer) {
        if (!answer.replacedNothing()) {
            room.owed = room.owed.answered(answer.how());
        }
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

    private void plainPlay(RoomEvent.PlainPlay play) {
        if (play.loaded() != Loaded.RELAY && (room.owed == null || !room.owed.key().equals(play.key()))) {
            return;
        }
        room.owed = new Owed(room.at.seq(), room.number, play.key(), Cause.PRESSED, room.now, room.now,
            RoomFacts.firstDue(Cause.PRESSED, play.loaded(), room.now), List.of(), play.loaded(), Delivery.ANSWERED,
            RoomEvent.By.PRESS, play.pressedAt(), false, play.address(), null, false);
        room.restoreUntil = RoomFacts.NEVER;
        sent(play.key(), play.address(), play.loaded(), null, false, false, play.pressedAt());
        since();
    }

    private void otherPlayed() {
        ended();
        room.kept = null;
        // What it loaded has no address here, so which reports are older than it can't be told.
        room.news = News.none();
    }

    /** An address sent without an answer, found stopped on the speaker: the load has landed. */
    boolean landed(Observation seen) {
        if (seen.doing() != Doing.STOPPED) {
            return false;
        }
        Sent sent = room.unanswered.get(seen.address());
        // Standing stopped there as when it went out is no landing: the address stays unanswered.
        if (sent == null || sent.stood()) {
            return false;
        }
        room.unanswered.remove(seen.address());
        // A call may land for 10 minutes from its send; after that the stop is anyone's.
        if (room.now - sent.at() >= Restore.OWED_FOR) {
            return false;
        }
        Owed was = room.owed;
        // The open debt's own load keeps the debt whole; another's makes a new one of what was loaded last.
        room.owed = was != null && was.address().equals(sent.address()) ? was.landed(room.now) : landedAsNew(sent);
        since();
        // An allowed load of ours has landed: the room is alive. A restore is no sign of that.
        if (!sent.restore()) {
            room.aliveAt = room.now;
        }
        return true;
    }

    private Owed landedAsNew(Sent sent) {
        long due = dueNoEarlier(RoomFacts.firstDue(Cause.LOADED, sent.loaded(), room.now));
        // A joiner has the group's last station, and a group that never loaded has none: then what was sent.
        String key = room.lastKey == null ? sent.key() : room.lastKey;
        return new Owed(room.at.seq(), sent.load(), key, Cause.LOADED, room.now, room.now, due, List.of(),
            sent.loaded(), Delivery.ANSWERED, null, RoomFacts.NEVER, false, sent.address(), null, false);
    }

    private void judged(RoomEvent.Judged verdict) {
        Long last = room.judged.get(verdict.cause());
        // Something older than what the open debt counts from, or judged already.
        if (last != null && last == room.number || room.owed != null && verdict.since() - room.owed.from() < 0) {
            return;
        }
        if (silenced() || room.facts().resigned() || outOfReach()) {
            return;
        }
        Cause cause = verdict.cause();
        // A room a new run hears at its start is alive then; the others may have been quiet for hours.
        room.movedAt = Math.max(room.movedAt, verdict.sound());
        long alive = cause == Cause.LEFT_OVER ? room.now : room.facts().lastAlive(verdict.sound());
        long due = dueNoEarlier(RoomFacts.firstDue(cause, verdict.loaded(), verdict.since()));
        if (owe(cause, alive, verdict.since(), due,
                fresh(verdict.key(), cause, verdict.since(), due, verdict.loaded(), verdict.address(), alive))) {
            room.judged.put(cause, room.number);
        }
    }

    /**
     * What a loss owes, by when the room was last alive: a debt is made only if that is 10 minutes back at most, and is
     * as old as that; an open one takes the cause and, if the room has been alive since it was made, starts its age
     * again.
     */
    private boolean owe(Cause cause, long alive, long from, long due, Owed made) {
        boolean recent = room.now - alive <= Restore.OWED_FOR;
        if (room.owed == null || soundedSinceMade()) {
            if (!recent) {
                return false;
            }
            room.owed = made;
            room.restoreUntil = RoomFacts.NEVER;
            room.kept = null;
        } else {
            becomes(cause, alive, from, due);
        }
        since();
        return true;
    }

    /** The open debt takes the cause; its age starts again only if the room has been alive since it was made. */
    private void becomes(Cause cause, long alive, long from, long due) {
        room.owed = room.owed.because(cause, from, due);
        if (alive - room.owed.madeAt() > 0) {
            room.owed = room.owed.aged(alive);
        }
    }

    /**
     * Out of reach holds for the whole spell, and until the room has sound or a restore is answered: what the relay
     * finds meanwhile is the spell's doing.
     */
    private boolean outOfReach() {
        return room.owed != null && room.owed.cause() == Cause.OUT_OF_REACH && !room.owed.restored()
            && !soundedSinceMade();
    }

    /** A debt of a cause with no load of ours, made now and counted from {@code from}. */
    private Owed fresh(String key, Cause cause, long from, long due, Loaded loaded, String address, long madeAt) {
        return new Owed(room.at.seq(), 0, key, cause, madeAt, from, due, List.of(), loaded, Delivery.ANSWERED, null,
            RoomFacts.NEVER, false, address, null, false);
    }

    private void offline(RoomEvent.Offline offline) {
        boolean ours = offline.address() != null
            && (offline.doing() == Doing.PLAYING || offline.doing() == Doing.TRANSITIONING);
        room.movedAt = Math.max(room.movedAt, offline.sound());
        long alive = room.facts().lastAlive(offline.sound());
        // No first due until the first word.
        long due = room.now + Restore.OWED_FOR;
        if (room.owed != null) {
            // Whatever it last said, what is owed is now owed by the spell.
            becomes(Cause.OUT_OF_REACH, alive, room.now, due);
            since();
        } else if (ours && !silenced() && !room.facts().resigned()) {
            owe(Cause.OUT_OF_REACH, alive, room.now, due, fresh(offline.key(), Cause.OUT_OF_REACH, room.now, due,
                offline.loaded(), offline.address(), alive));
        }
        room.awaitingWord = true;
        room.spellAt = room.now;
        room.news = room.news.unmoved();
    }

    /**
     * A spell that only a failed read noticed (section 25.2): what is owed is owed by the spell, as after any other,
     * and what was just heard of it is its first word.
     */
    void unnoticedSpell() {
        becomes(Cause.OUT_OF_REACH, room.facts().lastAlive(RoomFacts.NEVER), room.now, room.now + Restore.OWED_FOR);
        since();
        room.spellAt = room.now;
        room.wordAt = room.now;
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
        // Not moved since a spell, the sound may be audio written into a dead connection: no movement.
        if (room.spellAt == RoomFacts.NEVER || room.movedAt - room.spellAt > 0) {
            room.movedAt = Math.max(room.movedAt, shut.sound());
        }
        long alive = room.facts().lastAlive(shut.sound());
        if (room.owed == null && sounding && room.wish.last() != Last.SILENCE) {
            owe(Cause.HANDED_BACK, alive, room.now, room.now, fresh(shut.key(), Cause.HANDED_BACK, room.now,
                room.now, shut.loaded(), shut.address(), alive));
        }
    }

    private void left(RoomEvent.Left left) {
        if (!openWhen(left.readAt()) || !left.decidedOn(room.owed)) {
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

    /** The debt, and the intents, of the room that led this music before: the later intent wins. */
    void inherit(RoomFacts from) {
        Dropout.inherit(room, from);
        Wish left = from.wish();
        if (left.stopSeen()) {
            // Section 21: a stop after the leaving was seen is the leave's own, and the leaver's only; one before it
            // was the group's, unless this room is read playing since.
            boolean after = left.act().at() - from.leftAt() > 0;
            Wish.Act held = room.wish.act();
            if (held != null && held.kind() == left.act().kind() && held.at() == left.act().at()) {
                room.wish = after ? room.wish.withAct(left.act().before()) : room.wish.handedDown();
            }
            left = after ? left.withAct(left.act().before()) : left.handedDown();
        }
        long mine = room.wish.since();
        long theirs = left.since();
        boolean ownPressWins = room.wish.press() != null && room.wish.pressedAt() - theirs > 0;
        if (!ownPressWins) {
            room.wish = theirs - mine > 0 || room.wish.press() == null ? room.wish.merged(left) : room.wish;
        }
        room.heardAt = Math.max(room.heardAt, from.heardAt());
        room.movedAt = Math.max(room.movedAt, from.movedAt());
        room.aliveAt = Math.max(room.aliveAt, from.aliveAt());
        // What a room last said is its own, but that one which has never reported takes the old leader's.
        if (room.said == null) {
            room.said = from.said();
            room.settled = from.settled();
        }
        room.comeToLead();
        room.shouldPlaySince = from.leftMoving();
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
            : handed.handed(Math.min(handed.madeAt(), room.owed.madeAt()),
                handed.tries() >= room.owed.tries() ? handed.tried() : room.owed.tried());
        room.restoreUntil = from.restoreUntil();
        room.lastKey = from.lastKey();
        ownWord();
    }

    /**
     * An inherited out of reach debt waits for no first word of the OLD leader: an heir within reach counts from the
     * hand-over, one that is out of reach itself from its own first word.
     */
    private void ownWord() {
        if (room.owed.cause() != Cause.OUT_OF_REACH) {
            return;
        }
        if (room.awaitingWord) {
            room.owed = room.owed.because(Cause.OUT_OF_REACH, room.owed.from(), room.owed.madeAt() + Restore.OWED_FOR);
        } else {
            firstWord();
        }
    }
}
