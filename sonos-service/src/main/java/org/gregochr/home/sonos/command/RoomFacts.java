package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Map;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.Restore.Observation;
import org.gregochr.home.sonos.command.Restore.Owed;

/**
 * What is known of one room's music over time, as a value: what was wanted, what it is owed and what was seen since.
 * No I/O and no clock: each thing learned is a {@link RoomEvent}, and gives the next facts, in the order they happened
 * ({@link Memory} keeps the order). {@link Restore#decide} is asked with them.
 *
 * @param wish the last intent
 * @param heardAt when the music was last heard
 * @param movedAt when it was last seen playing or about to, or our audio was known to reach a listener of it
 * @param aliveAt when a press ran for music, a person started it, a late load landed or a new run heard it
 * @param stoppedAt when it was last seen stopped
 * @param quietAt when it was last seen stopped or paused
 * @param owed the debt, or null
 * @param kept a debt left for something chosen, kept 10 s for an heir, or null
 * @param playedThere whether what a load was to replace has been seen playing since, or opening there after a spell
 * @param playedElsewhere whether something else has been seen playing since a spell began
 * @param elsewhere the last address not ours seen playing, or about to, since it began, or null
 * @param pausedSince the place, in the one order of what is learned, from which it is known to be paused, or NEVER
 * @param missed reads not answered, one after another
 * @param followsSince since when it is read following another player
 * @param regroupedAt when its group last changed
 * @param leads whether it leads this music
 * @param waiting how many commands for the group are accepted and not run
 * @param judging whether a stop is being judged
 * @param closing whether shutdown has begun
 * @param resignedAt when it was last given up on, or NEVER
 * @param address the address it was last seen holding, or null
 * @param awaitingWord whether it has been out of reach and not yet heard from
 * @param wordAt when it was first heard from after the last spell
 * @param spellAt when the last spell began
 * @param loads the loads sent and not answered, by their number
 * @param unanswered addresses sent without an answer, which may yet land, by address
 * @param said what it last reported
 * @param settled what it was last known to do, opening not counted
 * @param pauseExplains whether a pause or stop it says next is our own command's doing
 * @param playExplains whether a start it says next is our own command's doing
 * @param judged the last judgement of each cause that made a debt, so that one makes it once
 * @param restoreUntil when the last restore's wait ends
 * @param loadedAt when a load last went out
 * @param lastKey the station last loaded, or null
 * @param follows the room that leads the group this one has joined, or null if it leads itself
 * @param newLead whether it has come to lead from being a member and said nothing since: what it says next is a state
 * @param openedAt when the open debt was made or last renewed, or NEVER
 * @param news what of its speaker's reports may be from before our last load
 * @param leftAt when it last left as leader: its own time, which no later change of group moves
 * @param leftMoving when a leader left a group that was then moving on the debt's music: kept by that leader for
 *     its heir to take (section 21); else NEVER
 * @param shouldPlaySince at an heir, the leaving after which it should be found playing, or NEVER
 * @param onStation whether it was last seen on the debt's station, at either of its addresses
 * @param split the question a pair that split has open here, or null (section 21)
 * @param dropoutStop when a STOPPED was last taken as a dropout's own (W8), or NEVER
 * @param playedAt when it was last seen PLAYING, or NEVER
 */
record RoomFacts(Wish wish, long heardAt, long movedAt, long aliveAt, long stoppedAt, long quietAt, Owed owed,
                 Kept kept, boolean playedThere, boolean playedElsewhere, String elsewhere, long pausedSince,
                 int missed, long followsSince, long regroupedAt, boolean leads, int waiting, boolean judging,
                 boolean closing, long resignedAt, String address, boolean awaitingWord, long wordAt,
                 long spellAt,
                 Map<Long, Sent> loads,
                 Map<String, Sent> unanswered, Doing said, Doing settled, boolean pauseExplains, boolean playExplains,
                 Map<Cause, Long> judged, long restoreUntil, long loadedAt, String lastKey, String follows,
                 boolean newLead, long openedAt, News news,
                 long leftMoving, long leftAt,
                 long shouldPlaySince, boolean onStation, Split split,
                 long dropoutStop,
                 long playedAt) {

    /** A moment that never was. */
    static final long NEVER = Long.MIN_VALUE / 2;
    /** How long after a press a stop in the app may be undone once. */
    static final long QUICK = Duration.ofSeconds(30).toNanos();
    private static final long FIRST_RELAY = Duration.ofSeconds(5).toNanos();

    /** The last thing wanted of the room. */
    enum Last { MUSIC, SILENCE, NONE }

    /**
     * A load sent: its address, the station, which of the two addresses, and whether the speaker has been seen playing
     * there since, when it has arrived whatever its answer says. {@code at} is when it was sent. {@code stood} says the
     * room stood stopped at the address when it went out, and has been seen nowhere else since: standing so still is
     * then no landing. {@code overtaken} says somebody chose other music since: its landing is still ours, but
     * nothing is owed for it (section 26.4).
     */
    record Sent(long load, String key, String address, Loaded loaded, boolean arrived, long at, boolean restore,
                boolean stood, boolean overtaken) {

        /** A load as it goes out. */
        Sent(long load, String key, String address, Loaded loaded, boolean arrived, long at, boolean restore,
                boolean stood) {
            this(load, key, address, loaded, arrived, at, restore, stood, false);
        }

        /** This load, seen playing at its address. */
        Sent seenArrived() {
            return new Sent(load, key, address, loaded, true, at, restore, stood, overtaken);
        }

        /** This load, once the room has been seen other than stopped at its address. */
        Sent seenOtherwise() {
            return new Sent(load, key, address, loaded, arrived, at, restore, false, overtaken);
        }

        /** This load, with other music chosen since it went out. */
        Sent overtakenByAChoice() {
            return new Sent(load, key, address, loaded, arrived, at, restore, stood, true);
        }
    }

    /**
     * A pair split, both on our address, and who left is not known yet: the other room, the address the group held,
     * whether this is the one that led, whose debt it is, or the one that followed, whose read says, and when.
     */
    record Split(String other, String address, boolean keeps, long since) {

        /** The question is open only while the other room can answer: as long as an heir's debt takes to be due. */
        boolean open(long now) {
            return now - since < Restore.SETTLE;
        }
    }

    /** A debt kept for an heir until {@code until}. */
    record Kept(Owed owed, long until) {
    }

    /** A room of which nothing is known. */
    static RoomFacts fresh() {
        return new RoomFacts(Wish.none(), NEVER, NEVER, NEVER, NEVER, NEVER, null, null, false, false, null, NEVER, 0,
            NEVER, NEVER, true, 0, false, false, NEVER, null, false, NEVER, NEVER,
            Map.of(), Map.of(), null, null, false,
            false, Map.of(), NEVER, NEVER, null, null, false, NEVER, News.none(), NEVER, NEVER, NEVER, false,
                null, NEVER, NEVER);
    }

    /** When it was last alive: the latest of what is known here and the sound the event carries. */
    long lastAlive(long sound) {
        return Math.max(Math.max(heardAt, aliveAt), sound);
    }

    boolean owes(long load) {
        return owed != null && owed.load() == load;
    }

    Last last() {
        return wish.last();
    }

    /** Whether a silence reached the speaker. */
    boolean reached() {
        return wish.reached();
    }

    /** When the last intent counts from. */
    long silencedAt() {
        return wish.since();
    }

    long pressedAt() {
        return wish.pressedAt();
    }

    /** Whether music was pressed with nothing loaded since. */
    boolean asked() {
        return wish.musicPressedAt() != NEVER && wish.musicPressedAt() - loadedAt > 0;
    }

    /** Whether a stop is being judged, or a report waits for a read to say whether it is so. */
    boolean beingJudged() {
        return judging || news.doubted() != null;
    }

    /**
     * Whether the one read a doubted report or a handed stop asks for can be made: the call it may be older than has
     * ended.
     */
    boolean asksARead() {
        return (news.doubted() != null || wish.awaitsRead() || split != null && !split.keeps()) && loads.isEmpty();
    }

    boolean commandWaiting() {
        return waiting > 0;
    }

    boolean resigned() {
        return resignedAt != NEVER && !(wish.musicPressedAt() - resignedAt > 0) && !(heardAt - resignedAt > 0)
            && !(wish.act() != null && wish.act().kind() == Wish.Kind.START && wish.act().at() - resignedAt > 0);
    }

    /** Whether the silence is a stop that may be undone: within 30 s of a press whose music was not heard. */
    boolean quickStop() {
        Wish.Press press = wish.press();
        if (press == null || !press.music() || !wish.stopSeen() || wish.undone() == press.number()
                || heardSincePress()) {
            return false;
        }
        long after = wish.act().at() - press.at();
        return after >= 0 && after <= QUICK;
    }

    /** Whether the music has been heard since it was last pressed. */
    boolean heardSincePress() {
        return heardAt != NEVER && wish.press() != null && heardAt - wish.press().at() >= 0;
    }

    /** Whether the speaker has been heard from since the silence. */
    boolean wordSinceSilence() {
        return wordAt != NEVER && wordAt - silencedAt() >= 0;
    }

    /**
     * Whether music was pressed since it was last known to be moving, the debt's own press and any before that not
     * counted: a read can't say when a stop was, so it may then be older than the press.
     */
    boolean otherPressSinceMoving(Owed debt) {
        long pressed = wish.musicPressedAt();
        return pressed != NEVER && pressed - Math.max(Math.max(heardAt, movedAt), debt.pressAt()) > 0;
    }

    /** Whether it is known to have been paused since before the last press for music: by place, never by time. */
    boolean pausedBeforePress() {
        return pausedSince != NEVER && wish.musicPressedSeq() != NEVER && wish.musicPressedSeq() - pausedSince > 0;
    }

    /** Whether it has been out of reach and nothing has been seen moving since it was heard from again. */
    boolean unseenSinceSpell() {
        return wordAt != NEVER && movedAt - wordAt < 0 && movedAt - spellAt <= 0;
    }

    /** When a debt first becomes due, by its cause and address. */
    static long firstDue(Cause cause, Loaded loaded, long from) {
        return switch (cause) {
            case LOADED, PRESSED -> from + (loaded == Loaded.RELAY ? FIRST_RELAY : Restore.SETTLE);
            case OUT_OF_REACH -> from + Restore.SETTLE;
            case STATION_FAILED, LISTENER_LOST, LEFT_OVER, HANDED_BACK -> from;
        };
    }

    /** Whether this is the sound of music: ours, and on the relay's address only with audio sent to one connected. */
    static boolean heard(Observation seen, Evidence evidence) {
        return seen.doing() == Doing.PLAYING && (seen.direct() || seen.relayed() && evidence.connectedSent());
    }

    /**
     * The next facts.
     *
     * @param what what was learned, but not of another room
     * @param at when it happened
     * @param number the event's own number
     * @return the facts then
     */
    RoomFacts on(RoomEvent what, Mark at, long number) {
        RoomChange next = new RoomChange(this, at, number);
        next.apply(what);
        return next.facts();
    }

    /** The next facts when it takes over from the room that led this music before. */
    RoomFacts inheriting(RoomFacts from, Mark at) {
        RoomChange next = new RoomChange(this, at, at.seq());
        new RoomDebts(next).inherit(from);
        return next.facts();
    }

    /** The next facts when its debt's load, sent to another room's speaker, is answered. */
    RoomFacts answeredElsewhere(RoomEvent.Answered answer, Mark at) {
        RoomChange next = new RoomChange(this, at, answer.load());
        new RoomDebts(next).answeredDebt(answer);
        return next.facts();
    }

    /** The same facts with this question of a split pair open, or none. */
    RoomFacts splitting(Split next, Mark at) {
        RoomChange change = new RoomChange(this, at, at.seq());
        change.split = next;
        return change.facts();
    }

    /** The next facts when the room that leads this music now takes its debt over: it has none left here. */
    RoomFacts handedOn(Mark at) {
        RoomChange next = new RoomChange(this, at, at.seq());
        next.handedOn();
        return next.facts();
    }

    /** The next facts when it joins another's group: that group's record, its own ended, and the debt stays there. */
    RoomFacts joining(String leader, RoomFacts group, Mark at) {
        RoomChange next = new RoomChange(group, at, at.seq());
        next.joined(leader, this);
        return next.facts();
    }

    /** The next facts of a member when its leader's intents change: they are the group's (section 4). */
    RoomFacts wishing(Wish group, Mark at) {
        RoomChange next = new RoomChange(this, at, at.seq());
        next.wish = group;
        return next.facts();
    }
}
