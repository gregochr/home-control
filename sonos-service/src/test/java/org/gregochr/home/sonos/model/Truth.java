package org.gregochr.home.sonos.model;

import java.util.ArrayList;
import java.util.List;

/**
 * The owner's rules over what really happened. Written from the rules, not from the service: it is told only of
 * presses, of what the speakers really did and of what the service was shown, and says whether a load is allowed
 * and which rooms are owed their music. The coordinator's rulings of 28 Dec are in it:
 * <ul>
 * <li>after a failed move or way back of ours, the 10 minutes run from the failure (when the debt is made); for a
 * play accepted and then nothing, from that play or the last press for music;</li>
 * <li>a stop may be undone only for a play pressed here; after a play started in the Sonos app a stop is a
 * person's;</li>
 * <li>"really changing into playing" is playing after a known stopped or paused state; transitioning is no state of
 * its own; an unreachable spell changes no last known state, so a stop and start made unseen then is ambiguous; a
 * start made before the service was shown the stop of our own pause ends nothing;</li>
 * <li>a silence made by a stop in the app ends with any later playing of the coordinator, whatever started it.</li>
 * </ul>
 */
final class Truth extends Ledger {

    static final String CROSSING = "app-start-crossing-our-pause";
    static final String UNHEARD = "app-start-report-lost-or-late";

    /** A deck pause, stop or fade's final pause, on the rooms of the group it was pressed for (R1). */
    void pressedSilence(List<Integer> group, long now, String what) {
        for (int number : group) {
            Room room = room(number);
            boolean startUnheard = !room.silenced && !room.pressedHere && !room.seen && room.play > 0
                && room.lastShownStill;
            room.silenced = true;
            room.reached = false;
            room.silencedBy = what;
            room.silences++;
            room.silencedAt = now;
            room.doubt = startUnheard ? CROSSING : null;
            room.shownStill = false;
            room.stillSincePause = false;
            room.stillAtPress = room.lastShownStill;
        }
    }

    /** Whether silence was pressed for any of them after {@code at}: "a play that runs late" after it is not music. */
    boolean silencePressedAfter(List<Integer> group, long at) {
        return group.stream().anyMatch(number -> room(number).silenced && room(number).silencedAt - at > 0);
    }

    /** A deck play, next, previous, favourite, item or stream (R2); it starts a new play of a person. */
    void pressedMusic(List<Integer> group, long now, boolean newPlay) {
        for (int number : group) {
            Room room = room(number);
            // Section 1, LAST INTENT: "the later of the two is the last intent", the press counted from {@code now}:
            // "when it RAN, if it ran, else from when it was pressed".
            if (room.why == Room.Why.PERSON_STOPPED && room.stoppedAt - now > 0
                    || room.silenced && room.silencedAt - now > 0) {
                continue;
            }
            room.silenced = false;
            room.left = false;
            room.resigned = false;
            endIfOver(room, now);
            room.failedMoves = 0;
            room.unseenStart = false;
            // Counted against a person's stop no report has told of (see why); "a refused press never makes a debt".
            room.pressesSinceHeard++;
            if (room.why != Room.Why.OURS && room.why != Room.Why.PERSON_STOPPED) {
                room.why = Room.Why.NEVER;
            }
            if (newPlay) {
                newPlay(room, now);
                room.heard = false;
                room.pressedHere = true;
                room.stoppedSincePress = false;
            }
        }
    }

    /**
     * Version 3: "New age (madeAt, tries 0): a press that ran" - a press alone gives an open debt none; a resigned
     * room's debt is over when "music is pressed". Open until "given up at the end of the last" wait.
     */
    private void endIfOver(Room room, long now) {
        boolean tries = room.tries < TRIES || now - room.lastTryAt < LAST_WAIT.toNanos();
        if (why(room) != Room.Why.OURS || !inWindow(room, now) || !tries) {
            room.pressAt = now;
            room.tries = 0;
            if (room.why == Room.Why.OURS) {
                room.why = Room.Why.NEVER;
                room.underDebt = false;
            }
        }
    }

    /** A press that went out to the speaker: version 3, "New age (madeAt, tries 0): a press that ran". */
    void pressRan(List<Integer> group, long now) {
        for (int number : group) {
            Room room = room(number);
            if (!room.silenced) {
                // A play that ran after the person's stop is the later of the two: "a toggle that runs as Play after
                // the speaker stopped is music (evening K1)".
                if (room.why == Room.Why.PERSON_STOPPED) {
                    room.why = Room.Why.NEVER;
                    room.over = false;
                }
                room.pressAt = now;
                room.tries = 0;
                room.cause = Room.Cause.PERSON_CAN_STOP;
            }
        }
    }

    /**
     * A load with Play of the service's own, no move, that may have reached the speaker: version 3, "after 5 tries"
     * RESTORE never. The reasons it is forbidden.
     */
    List<String> tried(List<Integer> group, long now) {
        List<String> broken = new ArrayList<>();
        for (int number : group) {
            room(number).lastTryAt = now;
            if (++room(number).tries > TRIES) {
                broken.add("V3: room " + number + " is loaded a sixth time for one debt");
            }
        }
        return broken;
    }

    private static void newPlay(Room room, long now) {
        room.playAt = now;
        room.play++;
        room.seen = false;
    }

    /** A person started the speaker in the Sonos app, and it really changed to playing (R2). */
    void appPlayed(List<Integer> group, long now) {
        for (int number : group) {
            Room room = room(number);
            room.unseenStart = room.silenced && !room.shownStill && !room.stillAtPress;
            room.resigned = false;
            room.silenced = false;
            room.left = false;
            room.why = Room.Why.NEVER;
            room.over = false;
            room.tries = 0;
            room.underDebt = false;
            room.cause = Room.Cause.PERSON_CAN_STOP;
            newPlay(room, now);
            room.pressedHere = false;
            room.startHeard = false;
        }
    }

    /**
     * A person's start in the app that the speaker carried out after our later pause had gone out, on a room already
     * known stopped or paused: whether the music playing is from before or after the pause cannot be told.
     */
    void startCrossedPause(List<Integer> group) {
        for (int number : group) {
            Room room = room(number);
            if (room.silenced && room.stillAtPress) {
                room.doubt = CROSSING;
            }
        }
    }

    /**
     * A speaker said STOPPED that our own load did not cause (while a load's Play is unanswered it may be ours, and
     * the caller says so instead). Version 3, section 3: "STOPPED from PLAYING or TRANSITIONING is a person's silence
     * (STEP-11), EXCEPT" the causes of {@link Room.Cause} and "a MOVE's relay load nobody connected to": those change
     * no intent. A stop that needs it is judged for quickStop when it is undone ({@link #mayUndo}).
     */
    void appStopped(List<Integer> group, long now) {
        for (int number : group) {
            Room room = room(number);
            room.stoppedSincePress = true;
            if (mayBeOurMove(room)) {
                if (room.why != Room.Why.OURS) {
                    room.debtAt = now;
                }
                room.why = Room.Why.OURS;
                room.underDebt = true;
            } else if (room.cause == Room.Cause.PERSON_CAN_STOP) {
                personStopped(room, now);
            }
        }
    }

    /**
     * Version 3, section 3: "PAUSED is a person's", and the quickStop, "one STOPPED within 30 s", does not undo it.
     * Also row 16, of the address an unsure load was to replace: "never undone".
     */
    @Override
    void appPaused(List<Integer> group, long now) {
        for (int number : group) {
            Room room = room(number);
            personStopped(room, now);
            room.underDebt = false;
            room.undone = room.play;
        }
    }

    private static void personStopped(Room room, long now) {
        room.why = Room.Why.PERSON_STOPPED;
        room.stoppedAt = now;
        room.over = true;
        room.stopReported = false;
    }

    private static boolean mayBeOurMove(Room room) {
        return room.checkOpen && !room.connectedSinceMove;
    }

    /** A report, no read, has told the service that the speaker stopped or paused. */
    void stopReported(int number) {
        room(number).stopReported |= room(number).why == Room.Why.PERSON_STOPPED;
    }

    /**
     * A press of ours that sends Play makes the debt, if there is none, or replaces it: section 2's "own press (the
     * one that made it)", and "a press of something else replaces it".
     */
    void armedByPress(List<Integer> group, long now, boolean replaces) {
        boolean[] own = new boolean[group.size()];
        for (int i = 0; i < own.length; i++) {
            own[i] = replaces || !room(group.get(i)).underDebt;
            // "No debt but by LOADED or PRESSED".
            room(group.get(i)).resigned = false;
        }
        ourFailure(group, now, false);
        for (int i = 0; i < own.length; i++) {
            if (own[i]) {
                Room room = room(group.get(i));
                room.debtByPress = true;
                // "the debt's OWN press (the one that made it) and any before that not counted".
                room.pressesSinceHeard = 1;
            }
        }
    }

    /** Version 3: a later event "changes cause and from and keeps madeAt and tries". */
    @Override
    void cause(List<Integer> group, Room.Cause cause) {
        // Section 2: "OUT_OF_REACH holds for the whole spell, and until the room has SOUND or a restore is answered: a
        // listener dropped or a station judged failed meanwhile ... changes neither cause nor from".
        boolean consequence = cause == Room.Cause.STATION_FAILED || cause.name().startsWith("LOST");
        group.stream().map(this::room).filter(room -> !consequence || room.cause != Room.Cause.OUT_OF_REACH)
            .forEach(room -> room.cause = cause);
    }

    /**
     * A restore finds the speaker stopped: section 3, "ANY restore of a room that was STOPPED since that press uses"
     * the quickStop "up", whoever or whatever stopped it, our own load's landing too.
     */
    void stoodStopped(List<Integer> group) {
        group.forEach(number -> room(number).stoppedSincePress = true);
    }

    /**
     * Version 3, section 2: OUT_OF_REACH is "made when the leader goes offline while PLAYING or TRANSITIONING our
     * station".
     */
    void outOfReach(List<Integer> group, long now) {
        owedAgain(group, now);
        cause(group, Room.Cause.OUT_OF_REACH);
    }

    /** Another source chosen in the app: nothing of ours is owed there, and what it plays is a person's (R2). */
    void switched(List<Integer> group, boolean plays, long now) {
        for (int number : group) {
            Room room = room(number);
            if (why(room) == Room.Why.OURS) {
                room.keptUntil = now + HEIR.toNanos();
                room.keptDebtAt = Math.max(room.pressAt, room.debtAt);
            }
        }
        if (plays) {
            appPlayed(group, now);
        }
        for (int number : group) {
            Room room = room(number);
            room.why = Room.Why.NEVER;
            room.resigned = false;
            room.tries = 0;
            room.underDebt = false;
            room.checkOpen = false;
            room.chosen = null;
        }
    }

    /** What happened cannot be told apart by the service: both answers are allowed, under this name. */
    void either(List<Integer> group, String name) {
        for (int number : group) {
            Room room = room(number);
            room.why = Room.Why.EITHER;
            room.either = name;
        }
    }

    /** The speaker stopped or failed to start through something of ours (R4, R5). */
    void ourFailure(List<Integer> group, long now, boolean ofAMove) {
        for (int number : group) {
            Room room = room(number);
            room.failedMoves += ofAMove && room.move > 0 ? 1 : 0;
            if (room.resigned) {
                continue;
            }
            newDebtIfNone(room);
            // Section 2: "Only a silence that REACHED the speaker keeps a cause from making a debt"; one that did not
            // lets it be made, suspended (row 6).
            if (room.over || silenceArrived(room)) {
                continue;
            }
            if (room.why != Room.Why.PERSON_STOPPED && room.why != Room.Why.EITHER) {
                if (ofAMove && room.why != Room.Why.OURS) {
                    room.debtAt = now;
                }
                room.why = Room.Why.OURS;
            }
        }
    }

    private static boolean silenceArrived(Room room) {
        return room.silenced && room.reached && room.doubt == null;
    }

    /** A debt made now is no press's own until {@link #armedByPress} says so. */
    private static void newDebtIfNone(Room room) {
        if (!room.underDebt) {
            room.debtByPress = false;
            room.underDebt = !silenceArrived(room) && room.play > 0;
        }
    }

    /**
     * A speaker sounds one of our stations. Version 3, section 1, SOUND: the relay or "the station's OWN address";
     * "PLAYING what was replaced, or something chosen, pays nothing", and callers do not bring it here.
     */
    void playing(int number) {
        room(number).why = Room.Why.NEVER;
        room(number).tries = 0;
        room(number).underDebt = false;
        // Section 1, HEARD: "SOUND at some time since from". Only what really sounds comes here.
        room(number).heard = true;
        room(number).resigned = false;
        room(number).pressesSinceHeard = 0;
        room(number).debtByPress = false;
        room(number).cause = Room.Cause.PERSON_CAN_STOP;
    }

    /** The service was shown that the speaker plays. */
    void shownPlaying(int number) {
        Room room = room(number);
        room.seen = true;
        // After a pause of ours, only a stop seen since it went out is one the start can be told from.
        room.startHeard |= !room.pressedHere && (room.silences > 0 ? room.stillSincePause : room.lastShownStill);
        // A stop or pause seen since ours went out: this PLAYING is a start, and ends the silence.
        if (CROSSING.equals(room.doubt) && room.stillSincePause) {
            room.silenced = false;
            room.doubt = null;
            room.why = Room.Why.NEVER;
        }
    }

    /** Our pause has gone out: only what the service is shown from now tells a start after it. */
    void pauseSent(List<Integer> group) {
        group.forEach(number -> room(number).stillSincePause = false);
    }

    void shownMoving(int number) {
        room(number).lastShownStill = false;
    }

    void shownStill(int number) {
        room(number).shownStill = true;
        room(number).stillSincePause = true;
        // Seen a stop, the start that follows is heard as one.
        room(number).unseenStart = false;
        room(number).lastShownStill = true;
    }

    /** The room is loaded again, which closes a move's check. */
    void loaded(List<Integer> group) {
        group.forEach(number -> {
            room(number).checkOpen = false;
            room(number).over = false;
        });
    }

    /**
     * A silence the speaker carried out ends the debt for good. One that never reached it only suspends it: a later
     * press for music lets it be collected.
     */
    void silenceReached(List<Integer> group) {
        group.forEach(number -> {
            Room room = room(number);
            room.over = true;
            room.reached = true;
            // 3.5: "A silence that reached the speaker (it ran, or was seen in the app) ends the debt." One that did
            // not "only suspends it".
            room.why = Room.Why.NEVER;
            room.underDebt = false;
        });
    }

    void connected(List<Integer> group) {
        group.forEach(number -> room(number).connectedSinceMove = true);
    }

    /** We sent a load with play to a room that really was playing: a move. */
    void moved(List<Integer> group) {
        for (int number : group) {
            Room room = room(number);
            room.resigned = false;
            room.move++;
            // Section 2, movedSounding: a move is of a room that sounds, so its music has been heard.
            room.heard = true;
            // Version 3: a move is a new age.
            room.tries = 0;
            room.debtAt = Long.MIN_VALUE / 2;
            room.why = room.why == Room.Why.OURS ? Room.Why.NEVER : room.why;
            room.checkOpen = true;
            room.connectedSinceMove = false;
        }
    }

    /**
     * Whether a person started a room of the group after its silence and nothing the service read or was told since
     * showed it: a read finding it playing cannot tell that from a pause that did not take effect.
     */
    boolean appStartUnheard(List<Integer> group) {
        return group.stream().map(this::room).anyMatch(room -> !room.pressedHere && !room.startHeard
            && room.silences > 0 && room.playAt > room.silencedAt);
    }

    /**
     * Which of the two kinds an unheard start is: told of its music with no stop or pause seen since ours went out,
     * the service cannot tell it from a pause that did not take; told nothing, the report is lost or late.
     */
    String unheardKind(List<Integer> group) {
        return group.stream().anyMatch(number -> room(number).seen) ? CROSSING : UNHEARD;
    }

    void left(int number) {
        room(number).left = true;
    }

    /** A new coordinator is judged by the group's record (R6). */
    @Override
    void takeOver(int from, int to) {
        room(to).takeFrom(room(from));
    }

    /**
     * Version 3, section 4: "if that leaves one each (a pair split in two) and both hold our address, the debt stays
     * with the leader it belongs to".
     */
    void pairSplit(int leader, int heir) {
        room(leader).left = false;
        room(heir).why = Room.Why.NEVER;
        room(heir).underDebt = false;
    }

    /** 3.5: a relayed room stopped by the relay's death, or while out of reach, gets its music back. */
    void owedAgain(List<Integer> group, long now) {
        for (int number : group) {
            Room room = room(number);
            if (room.resigned) {
                continue;
            }
            newDebtIfNone(room);
            // A silence that reached the speaker is not undone by what stopped it.
            if (!silenceArrived(room) && !room.over) {
                // Version 3: "One EVENT makes a debt once"; another "keeps madeAt and tries".
                if (room.why != Room.Why.OURS) {
                    room.debtAt = now;
                }
                room.why = Room.Why.OURS;
            }
        }
    }

    /** A crash loses what was owed: a room found stopped by the next run stays stopped (3.5, start-up). */
    void debtLost(int number) {
        Room room = room(number);
        room.checkOpen = false;
        if (room.why == Room.Why.OURS || room.why == Room.Why.EITHER) {
            room.why = Room.Why.NEVER;
        }
    }

    void restartForgets(int number) {
        Room room = room(number);
        if (room.silenced) {
            room.doubt = "silence-before-restart";
        }
    }

}
