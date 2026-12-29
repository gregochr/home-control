package org.gregochr.home.sonos.model;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** What {@link Truth} holds of each room, and what it lets a load of the service's own do. */
abstract class Ledger {

    /** R4: how long after the play or the last press music stays owed. */
    static final Duration OWED = Duration.ofMinutes(10);
    /** R3: how long after a play an unheard stop may be undone. */
    static final Duration UNDO = Duration.ofSeconds(30);
    /** 3.5 and version 3: "At most 5 tries". */
    static final int TRIES = 5;
    /** Version 3, section 4: how long a debt ended by another choice is kept for an heir. */
    static final Duration HEIR = Duration.ofSeconds(10);
    /** Version 3, section 2: the wait after the fifth restore. */
    static final Duration LAST_WAIT = Duration.ofSeconds(200);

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

    /**
     * Why the room is silent. Version 3, section 2: a person's stop found by a read "further needs: no music pressed,
     * accepted or refused, since the room was last KNOWN TO BE MOVING (evening P)", the debt's OWN press (the one that
     * made it) "and any before that not counted". With such a press it is not one, and what was owed is owed.
     */
    final Room.Why why(Room room) {
        boolean voided = room.why == Room.Why.PERSON_STOPPED && !room.stopReported && room.underDebt
            && room.pressesSinceMoving > 0;
        return voided ? Room.Why.OURS : room.why;
    }

    /** Seen PLAYING or TRANSITIONING by a report or a read, or our audio going to a listener of the room. */
    void knownMoving(List<Integer> group) {
        group.forEach(number -> room(number).pressesSinceMoving = 0);
    }

    /** The room is alive now: see {@link Room#aliveAt}. */
    void alive(List<Integer> group, long now) {
        group.forEach(number -> room(number).aliveAt = now);
    }

    /**
     * A load with Play of the service's own, no move, that may have reached the speaker: version 3, "after 5 tries"
     * RESTORE never. The reasons it is forbidden.
     */
    List<String> tried(List<Integer> group, long now) {
        List<String> broken = new ArrayList<>();
        for (int number : group) {
            room(number).lastTryAt = now;
            room(number).pressesSinceFrom = 0;
            if (++room(number).tries > TRIES) {
                broken.add("V3: room " + number + " is loaded a sixth time for one debt");
            }
        }
        return broken;
    }

    /** A rule broken on purpose: see {@link IdealService.Flaw#DATES_FROM_THE_EVENT}. */
    boolean datesFromTheEvent;

    /** A debt is made now; its age is LAST ALIVE's all the same. */
    final void debtMade(Room room, long now) {
        room.debtAt = now;
        if (datesFromTheEvent) {
            room.aliveAt = now;
        }
    }

    /** Section 11, check 2: "the stop it undoes is no silence any more": that restore's own later tries are owed. */
    final void stopUndone(List<Integer> group) {
        for (int number : group) {
            Room room = room(number);
            if (room.why == Room.Why.PERSON_STOPPED) {
                room.why = Room.Why.OURS;
                room.underDebt = true;
                room.over = false;
            }
        }
    }

    static boolean inWindow(Room room, long now) {
        // Section 2: a debt's age counts from LAST ALIVE, never from the event that made it.
        return now - room.aliveAt <= OWED.toNanos();
    }


    /** Whether a room that is stopped is owed its music now (for liveness). */
    boolean owed(int number, long now) {
        Room room = room(number);
        return !room.silenced && !room.left && why(room) == Room.Why.OURS && room.play > 0 && inWindow(room, now)
            && room.tries < TRIES;
    }

    /** Whether a person's stop of a room may be undone now (R3), without using the undo up. */
    boolean mayUndo(int number, long now) {
        Room room = room(number);
        return !room.silenced && !room.left && why(room) == Room.Why.PERSON_STOPPED && room.pressedHere && !room.heard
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
            boolean usesUp = room.stoppedSincePress && why(room) != Room.Why.PERSON_STOPPED;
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
        switch (why(room)) {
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
        } else if (room.heard) {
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

    /** Whether something is owed, or would be but for silence. */
    boolean holdsDebt(int number) {
        return room(number).underDebt;
    }

    /**
     * A LEAVE of section 6 ends what is owed, and nothing later of the same play wakes it: the quickStop is gone with
     * it. {@code resign} for EXPIRED and GAVE_UP.
     */
    void ended(List<Integer> group, boolean resign) {
        for (int number : group) {
            Room room = room(number);
            room.why = Room.Why.NEVER;
            room.underDebt = false;
            room.undone = room.play;
            room.resigned |= resign;
        }
    }

    /** Version 3, section 2: "A press of something else replaces it." */
    void replacedByPress(List<Integer> group) {
        for (int number : group) {
            Room room = room(number);
            room.why = Room.Why.NEVER;
            room.underDebt = false;
        }
    }

    /**
     * A person stopped what an unsure load of ours was to replace. Row 16: "wasThere, STOPPED or PAUSED, and it was
     * PLAYING there at from or since, and no music pressed since but for the debt's own press: LEAVE
     * STOPPED_BY_PERSON". With another press since, row 17 sends it on: the stop changes nothing.
     */
    void stoppedReplaced(List<Integer> group, long now) {
        for (int number : group) {
            Room room = room(number);
            // And "never while the cause is OUT_OF_REACH and nothing has had SOUND since".
            if (room.cause == Room.Cause.OUT_OF_REACH || room.pressesSinceFrom > 0) {
                room.stoppedSincePress = true;
            } else {
                appPaused(List.of(number), now);
            }
        }
    }

    /**
     * A coordinator leaves and the next takes its music. Section 4: "After LEAVE CHOSEN_ELSE the debt is kept 10 s for
     * an heir only ... only handed on if a group change turns up", to one that still shows our address.
     */
    void heir(int from, int to, long now, boolean showsOurs) {
        takeOver(from, to);
        Room next = room(to);
        if (showsOurs && next.keptUntil - now > 0) {
            next.why = Room.Why.OURS;
            next.debtAt = next.keptDebtAt;
            next.underDebt = true;
        }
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

    /**
     * Version 3, section 3: the exceptions that hang on a cause "hold until a restore of that debt has been ANSWERED.
     * From then on the room is judged as after any direct load". A refused or lost restore changes nothing.
     */
    void restoreAnswered(List<Integer> group) {
        cause(group, Room.Cause.PERSON_CAN_STOP);
    }

    abstract void appPaused(List<Integer> group, long now);

    abstract void takeOver(int from, int to);

    abstract void cause(List<Integer> group, Room.Cause cause);

    /**
     * Version 3, section 2: "a room that goes out of reach with ANY debt open ... is OUT_OF_REACH from then on,
     * whatever it last said", keeping the debt's age, tries and address.
     */
    final void goesWithItsDebt(List<Integer> group) {
        if (group.stream().anyMatch(this::holdsDebt)) {
            cause(group, Room.Cause.OUT_OF_REACH);
        }
    }
}
