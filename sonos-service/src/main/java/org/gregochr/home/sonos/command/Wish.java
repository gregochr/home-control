package org.gregochr.home.sonos.command;

/**
 * What was last wanted of a room, in two steps: the last press for it, by when it was pressed, against the last thing
 * a person did at the speaker, by when it was seen. The press counts from when it ran, if it ran, else from when it
 * was pressed. The later of the two is the last intent.
 *
 * @param press the last press, or null
 * @param act the last thing done at the speaker, or null
 * @param musicPressedAt when music was last pressed, accepted or refused
 * @param musicPressedSeq the place of that press in the one order of what is learned, or NEVER
 * @param undone the number of the press whose one stop has been used up, else 0
 */
record Wish(Press press, Act act, long musicPressedAt, long musicPressedSeq, long undone) {

    /** A press. */
    record Press(long number, long at, long ranAt, boolean music, boolean reached, long seq) {

        /** When it counts from. */
        long since() {
            return ranAt == RoomFacts.NEVER ? at : ranAt;
        }
    }

    /** What a person can do at the speaker. */
    enum Kind { PAUSE, STOP, START }

    /**
     * A thing done at the speaker; a stop keeps what was done before it, should it turn out to be no one's.
     * {@code handed} says it is a stop seen at the leader this room has since taken over from (section 21), and
     * {@code unread} that this room has not been read since.
     */
    record Act(Kind kind, long at, Act before, boolean handed, boolean unread) {

        Act(Kind kind, long at, Act before) {
            this(kind, at, before, false, false);
        }
    }

    static Wish none() {
        return new Wish(null, null, RoomFacts.NEVER, RoomFacts.NEVER, 0);
    }

    /** Whether the thing done at the speaker is the last intent. */
    boolean actGoverns() {
        return act != null && (press == null || act.at() - press.since() > 0);
    }

    /** The last intent. */
    RoomFacts.Last last() {
        if (actGoverns()) {
            return act.kind() == Kind.START ? RoomFacts.Last.MUSIC : RoomFacts.Last.SILENCE;
        }
        if (press == null) {
            return RoomFacts.Last.NONE;
        }
        return press.music() ? RoomFacts.Last.MUSIC : RoomFacts.Last.SILENCE;
    }

    /** Whether a silence reached the speaker. */
    boolean reached() {
        return actGoverns() || press != null && press.reached();
    }

    /** Whether the last intent is a stop seen made in the app or on the speaker. */
    boolean stopSeen() {
        return actGoverns() && act.kind() == Kind.STOP;
    }

    /** When the last intent counts from, or NEVER. */
    long since() {
        if (actGoverns()) {
            return act.at();
        }
        return press == null ? RoomFacts.NEVER : press.since();
    }

    long pressedAt() {
        return press == null ? RoomFacts.NEVER : press.at();
    }

    Wish pressed(Press next) {
        return next.music() ? new Wish(next, act, next.at(), next.seq(), undone)
            : new Wish(next, act, musicPressedAt, musicPressedSeq, undone);
    }

    /** The command of a press ran; a press no longer the last changes nothing of the intent. */
    Wish ran(long number, boolean music, long at) {
        if (press == null || press.number() != number) {
            return this;
        }
        Press next = new Press(number, press.at(), at, music, !music, press.seq());
        return music ? new Wish(next, act, press.at(), press.seq(), undone)
            : new Wish(next, act, musicPressedAt, musicPressedSeq, undone);
    }

    /** A thing done at the speaker; a stop after a stop seen uses up the one that may be undone. */
    Wish did(Kind kind, long at) {
        long used = kind == Kind.STOP && stopSeen() && press != null ? press.number() : undone;
        Act before = kind == Kind.STOP && act != null ? new Act(act.kind(), act.at(), null) : null;
        return new Wish(press, new Act(kind, at, before), musicPressedAt, musicPressedSeq, used);
    }

    /** Whether the stop seen is one handed down by the room that led before. */
    boolean stopHanded() {
        return stopSeen() && act.handed();
    }

    /** The stop seen, marked as handed down by the room that led before; a read is to say whether it holds. */
    Wish handedDown() {
        return act.handed() ? this : withAct(new Act(act.kind(), act.at(), act.before(), true, true));
    }

    /** Whether a stop handed down still waits for a read of this room. */
    boolean awaitsRead() {
        return stopHanded() && act.unread();
    }

    /** This room was read, at {@code at}: one no later than the stop says nothing of it. */
    Wish readAt(long at) {
        return awaitsRead() && at - act.at() > 0
            ? withAct(new Act(act.kind(), act.at(), act.before(), true, false)) : this;
    }

    /** A silence already asked is now known to have reached the speaker. */
    Wish silenceReached() {
        if (press == null || press.music() || press.reached()) {
            return this;
        }
        Press next = new Press(press.number(), press.at(), press.ranAt(), false, true, press.seq());
        return new Wish(next, act, musicPressedAt, musicPressedSeq, undone);
    }

    /** The one stop after the press is used up. */
    Wish usedUp() {
        return press == null ? this : new Wish(press, act, musicPressedAt, musicPressedSeq, press.number());
    }

    /** What was done at the speaker is as though it had not been. */
    Wish withoutAct() {
        return new Wish(press, null, musicPressedAt, musicPressedSeq, undone);
    }

    /** What was done at the speaker is as it was. */
    Wish withAct(Act was) {
        return new Wish(press, was, musicPressedAt, musicPressedSeq, undone);
    }

    /** This room's and another's: of each step, the later. */
    Wish merged(Wish other) {
        boolean theirs = other.pressedAt() - pressedAt() > 0;
        Press press1 = theirs ? other.press : press;
        Act act1 = other.act != null && (act == null || other.act.at() - act.at() > 0) ? other.act : act;
        long music = Math.max(musicPressedAt, other.musicPressedAt);
        long musicSeq = Math.max(musicPressedSeq, other.musicPressedSeq);
        return new Wish(press1, act1, music, musicSeq, theirs ? other.undone : undone);
    }
}
