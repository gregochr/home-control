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

    /** Why a room that is not playing is not. */
    enum Why { NEVER, MAY, PERSON_STOPPED, OURS, EITHER }

    /** What is known of one room. */
    static final class Room {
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
            // "Owed its music until it is heard again, or ... silence is asked of it" (3.5).
            room.why = Why.NEVER;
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
            room.pressAt = now;
            room.failedMoves = 0;
            room.unseenStart = false;
            // Music pressed: a room a person had stopped may be given it, whatever becomes of the command.
            if (room.why != Why.OURS) {
                room.why = Why.MAY;
            }
            if (newPlay) {
                newPlay(room, now);
                room.pressedHere = true;
            }
        }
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
            room.why = Why.NEVER;
            room.over = false;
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
     * A person stopped or paused a speaker that was not stopped, in the Sonos app. A stop of a moved room, with no
     * listener of it connected since the move and the check still open, is by R5 our own failure.
     */
    void appStopped(List<Integer> group, long now) {
        for (int number : group) {
            Room room = room(number);
            if (mayBeOurMove(room)) {
                if (room.why != Why.OURS) {
                    room.debtAt = now;
                }
                room.why = Why.OURS;
            } else {
                room.why = Why.PERSON_STOPPED;
                room.stoppedAt = now;
                room.over = true;
            }
        }
    }

    private static boolean mayBeOurMove(Room room) {
        return room.checkOpen && !room.connectedSinceMove;
    }

    /** Another source chosen in the app: nothing of ours is owed there, and what it plays is a person's (R2). */
    void switched(List<Integer> group, boolean plays, long now) {
        if (plays) {
            appPlayed(group, now);
        }
        for (int number : group) {
            Room room = room(number);
            room.why = Why.NEVER;
            room.checkOpen = false;
            room.chosen = null;
        }
    }

    /** What happened cannot be told apart by the service: both answers are allowed, under this name. */
    void either(List<Integer> group, String name) {
        for (int number : group) {
            Room room = room(number);
            room.why = Why.EITHER;
            room.either = name;
        }
    }

    /** The speaker stopped or failed to start through something of ours (R4, R5). */
    void ourFailure(List<Integer> group, long now, boolean ofAMove) {
        for (int number : group) {
            Room room = room(number);
            room.failedMoves += ofAMove && room.move > 0 ? 1 : 0;
            // Silence asked of a room: what we do to it then is owed to nobody.
            if (room.over || room.silenced && room.doubt == null) {
                continue;
            }
            if (room.why != Why.PERSON_STOPPED && room.why != Why.EITHER) {
                if (ofAMove && room.why != Why.OURS) {
                    room.debtAt = now;
                }
                room.why = Why.OURS;
            }
        }
    }

    /** The room's speaker is playing again. */
    void playing(int number) {
        room(number).why = Why.NEVER;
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
            room.why = Why.NEVER;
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
            room(number).over = true;
            room(number).reached = true;
        });
    }

    /** A speaker back from out of reach with silence still the last intent: the suspended debt goes for good. */
    void backAndSilent(List<Integer> group) {
        group.forEach(number -> {
            Room room = room(number);
            room.over |= room.silenced;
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

    void giveBackNotDone(List<Integer> group) {
        group.forEach(number -> room(number).givenBack = -1);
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
        Room old = room(from);
        Room next = room(to);
        next.silenced = old.silenced;
        next.silencedBy = old.silencedBy;
        next.playAt = old.playAt;
        next.pressAt = old.pressAt;
        next.play = old.play;
        next.seen = old.seen;
        next.undone = old.undone;
        next.why = old.why;
        next.over = old.over;
        next.reached = old.reached;
        next.either = old.either;
        next.silences = old.silences;
        next.silencedAt = old.silencedAt;
        next.doubt = old.doubt;
        next.chosen = old.chosen;
        next.failedMoves = old.failedMoves;
        next.stoppedAt = old.stoppedAt;
        next.move = old.move;
        next.checkOpen = old.checkOpen;
        next.debtAt = old.debtAt;
        next.pressedHere = old.pressedHere;
        next.unseenStart = old.unseenStart;
        next.stillSincePause = old.stillSincePause;
        next.startHeard = old.startHeard;
        next.shownStill = old.shownStill;
        next.lastShownStill = old.lastShownStill;
        next.stillAtPress = old.stillAtPress;
        next.connectedSinceMove = old.connectedSinceMove;
        next.givenBack = old.givenBack;
    }

    private static boolean inWindow(Room room, long now) {
        return now - Math.max(Math.max(room.playAt, room.pressAt), room.debtAt) <= OWED.toNanos();
    }

    /** Whether a room that is stopped is owed its music now (for liveness). */
    boolean owed(int number, long now) {
        Room room = room(number);
        return !room.silenced && !room.left && room.why == Why.OURS && room.play > 0 && inWindow(room, now);
    }

    /**
     * Judges a load with play that nobody asked for, sent to a speaker that is not playing: the reasons it is
     * forbidden, empty if it is allowed. Records what it uses up (NO REPEATS).
     */
    List<String> startOfStopped(List<Integer> group, long now) {
        List<String> broken = new ArrayList<>();
        for (int number : group) {
            Room room = room(number);
            if (room.silenced) {
                silencedStart(number, room, broken, "");
            } else if (room.left) {
                broken.add("R6: room " + number + " left a group and is started");
            } else {
                judgeStopped(number, room, now, broken);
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
            case MAY -> {
                if (!inWindow(room, now)) {
                    broken.add("R4: room " + number + " is started more than 10 minutes after the press");
                }
            }
            case NEVER -> broken.add("R2/R4: room " + number + " is started with nothing to owe it");
        }
    }

    private void judgeOwed(int number, Room room, long now, List<String> broken) {
        if (!inWindow(room, now)) {
            broken.add("R4: room " + number + " is started more than 10 minutes after the play or press");
        } else if (room.move > 0) {
            if (room.givenBack == room.move) {
                broken.add("REPEAT R5: room " + number + " is given back a second time for one move");
            }
            room.givenBack = room.move;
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
            // Silence asked of a room is not undone by what stopped it.
            if (!room.silenced && !room.over) {
                room.why = Why.OURS;
                room.debtAt = now;
            }
        }
    }

    void failedNow(List<Integer> group, long now) {
        group.forEach(number -> room(number).debtAt = now);
    }

    /** A crash loses what was owed: a room found stopped by the next run stays stopped (3.5, start-up). */
    void debtLost(int number) {
        Room room = room(number);
        room.checkOpen = false;
        if (room.why == Why.OURS || room.why == Why.EITHER) {
            room.why = Why.NEVER;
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
