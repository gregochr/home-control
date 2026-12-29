package org.gregochr.home.sonos.model;

/** What is known of one room. */
final class Room {

    /**
     * Version 3, section 3: the causes under which a STOPPED is nobody's silence ("cause STATION_FAILED or LEFT_OVER;
     * LISTENER_LOST not ended BY_SPEAKER; ... an OUT_OF_REACH debt until it has SOUND"). Every other cause, a load, a
     * press or a listener the speaker closed, is {@code PERSON_CAN_STOP}.
     */
    enum Cause { PERSON_CAN_STOP, STATION_FAILED, LEFT_OVER, LOST_STUCK, OUT_OF_REACH }

    /** Why a room that is not playing is not. */
    enum Why { NEVER, PERSON_STOPPED, OURS, EITHER }

    /** The speaker has been sent what {@code chosen} names: until then a refused press leaves the old content due. */
    boolean chosenSent;
    boolean silenced;
    String silencedBy = "";
    /** The room left a group and has not been wanted since (R6). */
    boolean left;
    long playAt = Long.MIN_VALUE / 2;
    /** The last press for music. */
    long pressAt = Long.MIN_VALUE / 2;
    /** When the debt for a failed move or way back of ours was made. */
    long debtAt = Long.MIN_VALUE / 2;
    /**
     * Version 3, section 1, LAST ALIVE: "the latest of: sound in the room; a music press that ran for it; a start of
     * our station in the app or on the speaker; an allowed load of ours landing; a new run hearing the room PLAYING or
     * TRANSITIONING at its start"; a move too, which section 2 gives a new age.
     */
    long aliveAt = Long.MIN_VALUE / 2;
    /** The play was pressed here, not in the Sonos app. */
    boolean pressedHere;
    /** A person started it before the service was shown the stop of our pause: the service may not see it. */
    boolean unseenStart;
    /** The service was shown a stop or pause since our pause went out. */
    boolean stillSincePause;
    /** The service was shown a start made in the app: it was told, or read, that it plays after a known stop. */
    boolean startHeard;
    /** The service was shown the speaker stopped or paused since the silence. */
    boolean shownStill;
    /** The last state the service was shown was stopped or paused; and whether it was at the pause. */
    boolean lastShownStill = true;
    boolean stillAtPress;
    int play;
    /** Moves of ours that brought no sound since the last press for music. */
    int failedMoves;
    /** What the last press for music named: a favourite's alias, the item or the stream; null if none did. */
    String chosen;
    /** The service was shown this play's music. */
    boolean seen;
    int undone = -1;
    Why why = Why.NEVER;
    /** A silence that reached the speaker has ended what was owed: only a new load or app start begins again. */
    boolean over;
    /** A pause asked here has been carried out. */
    boolean reached;
    /** The named ambiguity that leaves both answers open, while {@code why} is {@code EITHER}. */
    String either = "";
    /** Raised by each press for silence. */
    int silences;
    long silencedAt;
    /** Why the service cannot be sure of this silence, by a named ambiguity of 3.5; null if it can. */
    String doubt;
    /** When a person last stopped or paused the speaker. */
    long stoppedAt = Long.MIN_VALUE / 2;
    /** Our last move of a playing room, and whether a listener of the room has connected since. */
    int move;
    /** The move's connection check is open: until a speaker connects or the room is loaded again. */
    boolean checkOpen;
    boolean connectedSinceMove;
    /** Loads of the service's own for the debt there is. */
    int tries;
    /** When the last of those went out. */
    long lastTryAt = Long.MIN_VALUE / 2;
    /** What made the debt, as far as it decides whose a stop is. */
    Cause cause = Cause.PERSON_CAN_STOP;
    /** An event has made a debt that nothing has paid or ended. */
    boolean underDebt;
    /** A report has told the service of the person's stop there is. */
    boolean stopReported;
    /** Sound has come out of the room since the last press for music. */
    boolean heard;
    /** Presses for music since sound last came out of it, and whether one of them made the debt. */
    int pressesSinceHeard;
    boolean debtByPress;
    /** Music pressed since {@code from} of the open debt: row 16's "no music pressed since". */
    int pressesSinceFrom;
    /** Until when a debt ended because something else was chosen is kept for an heir, and when it was made. */
    long keptUntil = Long.MIN_VALUE / 2;
    long keptDebtAt;
    /** The speaker has been stopped since the last press for music. */
    boolean stoppedSincePress;
    /**
     * Version 3, section 2: "EXPIRED and GAVE_UP make the room RESIGNED: no debt but by LOADED or PRESSED, until its
     * address changes, music is pressed, a start is seen in the app, or it has SOUND".
     */
    boolean resigned;

    /**
     * Takes another room's record, as a new coordinator does (3.5: "A room that joins a group takes over the group's
     * record"; version 3, section 4: the heir gets the age, the tries, the cause and the intents, and "for the same
     * key: older madeAt, higher tries").
     */
    void takeFrom(Room old) {
        int most = Math.max(tries, old.tries);
        silenced = old.silenced;
        silencedBy = old.silencedBy;
        playAt = old.playAt;
        pressAt = old.pressAt;
        play = old.play;
        seen = old.seen;
        undone = old.undone;
        why = old.why;
        over = old.over;
        reached = old.reached;
        either = old.either;
        silences = old.silences;
        silencedAt = old.silencedAt;
        doubt = old.doubt;
        chosen = old.chosen;
        chosenSent = old.chosenSent;
        failedMoves = old.failedMoves;
        stoppedAt = old.stoppedAt;
        move = old.move;
        checkOpen = old.checkOpen;
        debtAt = old.debtAt;
        aliveAt = old.aliveAt;
        pressedHere = old.pressedHere;
        unseenStart = old.unseenStart;
        stillSincePause = old.stillSincePause;
        startHeard = old.startHeard;
        shownStill = old.shownStill;
        lastShownStill = old.lastShownStill;
        stillAtPress = old.stillAtPress;
        connectedSinceMove = old.connectedSinceMove;
        cause = old.cause;
        underDebt = old.underDebt;
        stopReported = old.stopReported;
        heard = old.heard;
        pressesSinceHeard = old.pressesSinceHeard;
        debtByPress = old.debtByPress;
        pressesSinceFrom = old.pressesSinceFrom;
        keptUntil = old.keptUntil;
        keptDebtAt = old.keptDebtAt;
        stoppedSincePress = old.stoppedSincePress;
        resigned = old.resigned;
        lastTryAt = old.lastTryAt;
        tries = most;
    }
}
