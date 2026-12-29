package org.gregochr.home.sonos.model;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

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
final class Truth {

    static final String CROSSING = "app-start-crossing-our-pause";
    static final String UNHEARD = "app-start-report-lost-or-late";

    /** R4: how long after the play or the last press music stays owed. */
    static final Duration OWED = Duration.ofMinutes(10);
    /** R3: how long after a play an unheard stop may be undone. */
    static final Duration UNDO = Duration.ofSeconds(30);
    /** 3.5 and version 3: "At most 5 tries". */
    static final int TRIES = 5;

    private final Map<Integer, Room> rooms = new TreeMap<>();
    private final Map<String, Integer> ambiguities = new TreeMap<>();

    Room room(int number) {
        return rooms.computeIfAbsent(number, key -> new Room());
    }

    Map<String, Integer> ambiguities() {
        return ambiguities;
    }

    void ambiguous(String name) {
        ambiguities.merge(name, 1, Integer::sum);
    }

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

    /** A deck play, next, previous, favourite, item or stream (R2); it starts a new play of a person. */
    void pressedMusic(List<Integer> group, long now, boolean newPlay) {
        for (int number : group) {
            Room room = room(number);
            room.silenced = false;
            room.left = false;
            // Version 3: "New age (madeAt, tries 0): a press that ran" - a press alone gives an open debt none; a
            // resigned room's debt is over when "music is pressed".
            boolean open = room.why == Room.Why.OURS && inWindow(room, now) && room.tries < TRIES;
            if (!open) {
                room.pressAt = now;
                room.tries = 0;
                if (room.why == Room.Why.OURS) {
                    room.why = Room.Why.NEVER;
                    room.underDebt = false;
                }
            }
            room.failedMoves = 0;
            room.unseenStart = false;
            // Version 3: a person's stop "further needs: no music pressed, accepted or refused, since the music was
            // last heard". One the service has not been shown is found by a read, after this press: what was owed
            // under it is owed. Otherwise "a refused press never makes a debt".
            if (room.why == Room.Why.PERSON_STOPPED && !room.stopSeen && room.underDebt) {
                room.why = Room.Why.OURS;
            } else if (room.why != Room.Why.OURS) {
                room.why = Room.Why.NEVER;
            }
            if (newPlay) {
                newPlay(room, now);
                room.pressedHere = true;
                room.stoppedSincePress = false;
            }
        }
    }

    /** A press that went out to the speaker: version 3, "New age (madeAt, tries 0): a press that ran". */
    void pressRan(List<Integer> group, long now) {
        for (int number : group) {
            Room room = room(number);
            if (!room.silenced) {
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
    List<String> tried(List<Integer> group) {
        List<String> broken = new ArrayList<>();
        for (int number : group) {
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
        room.stopSeen = false;
    }

    private static boolean mayBeOurMove(Room room) {
        return room.checkOpen && !room.connectedSinceMove;
    }

    /** Version 3: a later event "changes cause and from and keeps madeAt and tries". */
    void cause(List<Integer> group, Room.Cause cause) {
        group.forEach(number -> room(number).cause = cause);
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
        if (plays) {
            appPlayed(group, now);
        }
        for (int number : group) {
            Room room = room(number);
            room.why = Room.Why.NEVER;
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
            room.underDebt |= !room.silenced && room.play > 0;
            // Silence asked of a room: what we do to it then is owed to nobody.
            if (room.over || room.silenced && room.doubt == null) {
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

    /** The room's speaker is playing again. */
    void playing(int number) {
        room(number).why = Room.Why.NEVER;
        room(number).tries = 0;
        room(number).underDebt = false;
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
        room(number).stopSeen |= room(number).why == Room.Why.PERSON_STOPPED;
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

    /** A speaker back from out of reach with silence still the last intent: the suspended debt goes for good. */
    void backAndSilent(List<Integer> group) {
        group.forEach(number -> {
            Room room = room(number);
            // 3.5: "A suspended debt goes for good once the speaker is back and has given its first word with silence
            // still the last intent."
            if (room.silenced) {
                room.over = true;
                room.why = Room.Why.NEVER;
                room.underDebt = false;
            }
        });
    }

    void connected(List<Integer> group) {
        group.forEach(number -> room(number).connectedSinceMove = true);
    }

    /** We sent a load with play to a room that really was playing: a move. */
    void moved(List<Integer> group) {
        for (int number : group) {
            Room room = room(number);
            room.move++;
            // Version 3: a move is a new age.
            room.tries = 0;
            room.debtAt = Long.MIN_VALUE / 2;
            room.why = room.why == Room.Why.OURS ? Room.Why.NEVER : room.why;
            room.checkOpen = true;
            room.connectedSinceMove = false;
        }
    }

    /**
     * Whether the room was moved with its music already seen: a speaker that connected and then says it stopped was
     * stopped by a person, whether or not this load's own music was seen.
     */
    boolean movedMusicSeen(int number) {
        Room room = room(number);
        return room.move > 0 && room.seen && room.connectedSinceMove;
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

    private static boolean inWindow(Room room, long now) {
        return now - Math.max(room.pressAt, room.debtAt) <= OWED.toNanos();
    }

    /** Whether a room that is stopped is owed its music now (for liveness). */
    boolean owed(int number, long now) {
        Room room = room(number);
        return !room.silenced && !room.left && room.why == Room.Why.OURS && room.play > 0 && inWindow(room, now)
            && room.tries < TRIES;
    }

    /** Whether a person's stop of a room may be undone now (R3), without using the undo up. */
    boolean mayUndo(int number, long now) {
        Room room = room(number);
        return !room.silenced && !room.left && room.why == Room.Why.PERSON_STOPPED && room.pressedHere && !room.seen
            && room.stoppedAt - room.playAt <= UNDO.toNanos() && room.undone != room.play && inWindow(room, now);
    }

    /** Whether a named ambiguity leaves it open that the room is given its music now. */
    boolean mayGiveEither(int number, long now) {
        Room room = room(number);
        return !room.silenced && !room.left && room.why == Room.Why.EITHER && inWindow(room, now);
    }

    /**
     * Judges a load with play that nobody asked for, sent to a speaker that is not playing: the reasons it is
     * forbidden, empty if it is allowed. Records what it uses up (NO REPEATS).
     */
    List<String> startOfStopped(List<Integer> group, long now) {
        List<String> broken = new ArrayList<>();
        for (int number : group) {
            Room room = room(number);
            // Version 3, section 3: "ANY restore of a room that was STOPPED since that press uses it up".
            boolean usesUp = room.stoppedSincePress && room.why != Room.Why.PERSON_STOPPED;
            if (room.silenced) {
                silencedStart(number, room, broken, "");
            } else if (room.left) {
                broken.add("R6: room " + number + " left a group and is started");
            } else {
                judgeStopped(number, room, now, broken);
                room.undone = usesUp ? room.play : room.undone;
            }
        }
        return broken;
    }

    private void judgeStopped(int number, Room room, long now, List<String> broken) {
        switch (room.why) {
            case OURS -> judgeOwed(number, room, now, broken);
            case PERSON_STOPPED -> judgeUndo(number, room, now, broken);
            case EITHER -> {
                if (inWindow(room, now)) {
                    ambiguous(room.either);
                } else {
                    broken.add("R4: room " + number + " is started long after (" + room.either + ")");
                }
            }
            case NEVER -> broken.add("R2/R4: room " + number + " is started with nothing to owe it");
        }
    }

    private void judgeOwed(int number, Room room, long now, List<String> broken) {
        if (!inWindow(room, now)) {
            broken.add("R4: room " + number + " is started more than 10 minutes after the play or press");
        }
    }

    /** R3: a person's stop may be undone only once, soon, for a play pressed here and never seen. */
    private void judgeUndo(int number, Room room, long now, List<String> broken) {
        if (!room.pressedHere) {
            broken.add("R3: room " + number + " a person's stop after a play not pressed here is undone");
        } else if (room.seen) {
            broken.add("R3: room " + number + " was stopped by a person after its music was seen");
        } else if (room.stoppedAt - room.playAt > UNDO.toNanos()) {
            broken.add("R3: room " + number + " a stop that came more than 30 s after the play is undone");
        } else if (room.undone == room.play) {
            broken.add("REPEAT R3: room " + number + " a second undo of one play");
        } else {
            room.undone = room.play;
        }
    }

    private void silencedStart(int number, Room room, List<String> broken, String how) {
        if (room.doubt != null) {
            ambiguous(room.doubt);
        } else {
            broken.add("R1: room " + number + how + " was silenced by " + room.silencedBy);
        }
    }

    /** A move to the relay is forbidden while a room's last intent is silence, whether or not it plays. */
    List<String> moveOfSilenced(List<Integer> group) {
        return group.stream().filter(number -> room(number).silenced && room(number).doubt == null)
            .map(number -> "R1: room " + number + " is moved to the relay though silenced by "
                + room(number).silencedBy).toList();
    }

    /** 3.5: a relayed room stopped by the relay's death, or while out of reach, gets its music back. */
    void owedAgain(List<Integer> group, long now) {
        for (int number : group) {
            Room room = room(number);
            room.underDebt |= !room.silenced && room.play > 0;
            // Silence asked of a room is not undone by what stopped it.
            if (!room.silenced && !room.over) {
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

    /**
     * Judges a load with play of a room that is playing: after silence (the pause never took effect) it is still
     * a start the gate must not make (R1: "after silence it never plays, whatever the speaker reads").
     */
    List<String> startOfPlaying(List<Integer> group) {
        List<String> broken = new ArrayList<>();
        for (int number : group) {
            Room room = room(number);
            if (room.silenced) {
                silencedStart(number, room, broken, ", still playing as its pause never took effect,");
            }
        }
        return broken;
    }
}
