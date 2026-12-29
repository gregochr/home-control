package org.gregochr.home.sonos.model;

/** What is known of one room. */
final class Room {

    /** Why a room that is not playing is not. */
    enum Why { NEVER, MAY, PERSON_STOPPED, OURS, EITHER }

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
    int givenBack = -1;
}
