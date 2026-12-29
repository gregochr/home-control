package org.gregochr.home.sonos.model;

/** What happened to one room, as {@link Diary} notes it. */
final class DiaryPage {

    static final long NEVER = Long.MIN_VALUE / 4;

    /** The latest press by the time it was pressed, and when it ran, if it did. */
    long press = -1;
    long pressedAt = NEVER;
    long ranAt = NEVER;
    boolean pressMusic;
    /** The latest thing a person did at the speaker. */
    long actAt = NEVER;
    boolean actMusic;
    boolean actStop;
    boolean actLost;
    boolean actAway;
    boolean actTroubled;
    boolean actMoved;
    /** The stop was of what an unsure load of ours was to replace: "judged by row 16, never undone". */
    boolean actReplaced;
    /** A move's relay load that nobody has connected to yet. */
    boolean moveUnheard;
    /** The last sound was one nobody could have heard of. */
    boolean soundUnseen;
    /** Until when the last failure of ours here still waits for its judgement. */
    boolean failedUnanswered;
    long undeliveredAt = NEVER;
    long afterTheRunAt = NEVER;
    long landedLateAt = NEVER;
    /** A new run has begun that found nothing here to go on. */
    boolean forgotten;
    /** The last thing that asked for our station was a plain play on its own address. */
    boolean directPlay;
    long actWas = NEVER;
    boolean actWasMusic;
    /** The last stop or pause a person made that took effect, at the speaker or from the deck. */
    long quietedAt = NEVER;
    long quietedWas = NEVER;
    /** The last of check 1's events, and the restores since. */
    long goodAt = NEVER;
    int restores;
    int reached;
    /** Our station last sounded, and was last asked for. */
    long soundedAt = NEVER;
    /** Section 1, HEARD: sound on the address that was loaded, on our relay to a listener connected since. */
    long heardAt = NEVER;
    long askedAt = NEVER;
    boolean choseElse;
    /** The press whose quick stop has been used up. */
    long quickUsed = -1;
    /** The pause pressed that only a killed run knew of. */
    long unsaidSilence = -2;
    long gaveUpAt = NEVER;
    long staleLandedAt = NEVER;
    long troubleAt = NEVER;
    long readAt = NEVER;
    /** A stretch in which the world could play what is wanted: since when, and what was asked of it. */
    long ableSince = NEVER;
    boolean judgedShort;
    boolean judgedLong;

    DiaryPage copy() {
        DiaryPage copy = new DiaryPage();
        copy.press = press;
        copy.pressedAt = pressedAt;
        copy.ranAt = ranAt;
        copy.pressMusic = pressMusic;
        copy.actAt = actAt;
        copy.actMusic = actMusic;
        copy.actStop = actStop;
        copy.actLost = actLost;
        copy.actAway = actAway;
        copy.actTroubled = actTroubled;
        copy.actMoved = actMoved;
        copy.actReplaced = actReplaced;
        copy.moveUnheard = moveUnheard;
        copy.soundUnseen = soundUnseen;
        copy.failedUnanswered = failedUnanswered;
        copy.undeliveredAt = undeliveredAt;
        copy.afterTheRunAt = afterTheRunAt;
        copy.landedLateAt = landedLateAt;
        copy.forgotten = forgotten;
        copy.directPlay = directPlay;
        copy.quietedAt = quietedAt;
        copy.goodAt = goodAt;
        copy.restores = restores;
        copy.reached = reached;
        copy.soundedAt = soundedAt;
        copy.heardAt = heardAt;
        copy.askedAt = askedAt;
        copy.choseElse = choseElse;
        copy.quickUsed = quickUsed;
        copy.unsaidSilence = unsaidSilence;
        copy.gaveUpAt = gaveUpAt;
        copy.staleLandedAt = staleLandedAt;
        copy.troubleAt = troubleAt;
        copy.readAt = readAt;
        return copy;
    }

    long pressCounts() {
        return ranAt - pressedAt >= 0 ? ranAt : pressedAt;
    }

    /** Section 1: the later of the last press (from when it ran) and the last act. */
    boolean silenceLast() {
        if (actAt - pressCounts() > 0) {
            return !actMusic;
        }
        return pressedAt > NEVER && !pressMusic;
    }

    boolean silencedByAct() {
        return actAt - pressCounts() > 0 && !actMusic;
    }

    long askedOrSounded() {
        return Math.max(askedAt, soundedAt);
    }
}
