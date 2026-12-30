package org.gregochr.home.sonos.command;

import java.util.Set;
import static org.gregochr.home.sonos.command.Restore.Doing.PAUSED;
import static org.gregochr.home.sonos.command.Restore.Doing.PLAYING;
import static org.gregochr.home.sonos.command.Restore.Doing.STOPPED;
import static org.gregochr.home.sonos.command.Restore.Doing.TRANSITIONING;


import org.gregochr.home.sonos.command.RoomEvent.By;
import org.gregochr.home.sonos.evening.Evening.Address;

/** What is asked of the service in a random story: presses on the deck, and the loads they bring. */
abstract class HouseholdDeck extends HouseholdSpeakers {

    HouseholdDeck(long seed, Set<String> excused, StringBuilder log) {
        super(seed, excused, log);
    }

    long press(EveningRoom room, boolean music) {
        return press(room, music, false);
    }

    /** A press that loads something (a favourite, an album): never heard at the press. */
    long pressLoad(EveningRoom room) {
        long press = room.tell(new RoomEvent.Press(true, false, false), t);
        diaries.get(room.number).pressed(t, true);
        return press;
    }

    private long press(EveningRoom room, boolean music, boolean playOrPause) {
        Diary diary = diaries.get(room.number);
        boolean sounds = sounding(room);
        long press = room.tell(new RoomEvent.Press(music, music && sounds, playOrPause), t);
        diary.pressed(t, music);
        return press;
    }

    void ran(EveningRoom room, long press, RoomEvent.Did did) {
        room.book.tell(room.name(), press, new RoomEvent.PressRan(press, did), t);
        if (did != RoomEvent.Did.NOTHING) {
            Diary diary = diaries.get(room.number);
            diary.ran(t, did == RoomEvent.Did.PLAYED);
            boolean own = did == RoomEvent.Did.PLAYED && EveningRoom.direct(room.address);
            if (did == RoomEvent.Did.PLAYED && EveningRoom.relay(room.address)
                    || own && diary.owes(EveningRoom.key(room.address), t)) {
                diary.wants(t, EveningRoom.key(room.address));
            } else {
                // A plain play on the own address with no debt is like any on a Sonos: not asked (section 11).
                plainOnOwn += own ? 1 : 0;
                diary.wantsNothing();
            }
        }
    }

    /**
     * A play that never arrived over a speaker paused unseen: what a read then finds is as likely a pause since the
     * press, and row 20 takes it so.
     */
    void overUnseenPause(EveningRoom room) {
        Diary diary = diaries.get(room.number);
        if (room.doing == PAUSED && diary.pausedUnseen()) {
            diary.excuseSilence(Excuses.LOST_PAUSE);
        }
    }

    void favourite(EveningRoom room) {
        Address target = one(Weights.RADIO);
        String answer = one(Draw.ANSWERS, Weights.FAVOURITE_ANSWERS);
        trace(room, "favourite " + target + " " + answer);
        long press = pressLoad(room);
        if (!room.reachable) {
            return;
        }
        // What was wanted before the press: a call that never arrives leaves it so.
        Diary.Wanted before = diaries.get(room.number).asWanted();
        ran(room, press, RoomEvent.Did.PLAYED);
        diaries.get(room.number).asks(t, EveningRoom.key(target), target);
        long load = room.sent(By.PRESS, target, EveningRoom.at(t), t);
        if (answer.equals("NEVER_ARRIVES")) {
            neverArrives(room, load, before);
            return;
        }
        if (answer.equals("TIMES_OUT")) {
            overUnseenPause(room);
            lands(room, target);
            room.answered(load, Restore.Delivery.UNSURE, false, t);
            return;
        }
        room.drop(Restore.Ended.BY_SPEAKER);
        room.address = target;
        room.opening = !answer.equals("STOPPED");
        room.openFrom = t;
        room.doing = answer.equals("STOPPED") ? STOPPED : TRANSITIONING;
        room.answered(load, answer.equals("STOPPED") ? Restore.Delivery.UNSURE : Restore.Delivery.ANSWERED, false, t);
        if (!answer.equals("STOPPED")) {
            overtake(room, target);
        }
        room.report(stationAlive(room), t);
        if (answer.equals("STOPS_AFTER")) {
            stopOfOurOwn(room);
        }
    }

    /** The call is out for a while, the world going on, and then it is known never to have reached the speaker. */
    private void neverArrives(EveningRoom room, long load, Diary.Wanted before) {
        Diary.Wanted asked = diaries.get(room.number).asWanted();
        if (chance(Draw.ANSWERS, Weights.SOMETHING_MEANWHILE)) {
            meanwhile(room);
        }
        advance(draw(Draw.ANSWERS, Weights.NEVER_ARRIVES_AFTER));
        room.answered(load, null, false, t);
        // Whoever leads by now was handed what was asked for: it was never asked.
        diaries.values().stream().filter(diary -> diary.asWanted().same(asked))
            .forEach(diary -> diary.wantsAsBefore(before));
    }

    /** What may happen to a room while a call of ours is out. */
    abstract void meanwhile(EveningRoom room);

    /** The speaker reports the stop of what it replaced just after the answer, and then opens. */
    private void stopOfOurOwn(EveningRoom room) {
        Restore.Doing is = room.doing;
        advance(next(Draw.ANSWERS, Weights.OWN_STOP_AFTER));
        if (room.doing != is || !room.reachable) {
            return;
        }
        room.doing = STOPPED;
        room.report(stationAlive(room), t);
        room.doing = is;
        room.report(stationAlive(room), t);
    }

    void album(EveningRoom room) {
        if (!room.reachable) {
            return;
        }
        trace(room, "an album pressed");
        long press = pressLoad(room);
        if (chance(Draw.ANSWERS, Weights.ALBUM_NEVER_ARRIVES)) {
            // The call never reaches the speaker: as though it had not been sent.
            room.answered(room.tell(new RoomEvent.OtherPlayed(), t), null, false, t);
            return;
        }
        ran(room, press, RoomEvent.Did.PLAYED);
        diaries.get(room.number).wantsNothing();
        room.tell(new RoomEvent.OtherPlayed(), t);
        room.drop(Restore.Ended.BY_SPEAKER);
        room.address = Address.ALBUM;
        room.doing = PLAYING;
        room.opening = false;
        room.report(true, t);
    }

    static boolean moving(EveningRoom room) {
        return room.doing == PLAYING || room.doing == TRANSITIONING;
    }

    void pause(EveningRoom room) {
        trace(room, "deck pause");
        long press = press(room, false);
        if (!room.reachable || chance(Draw.ANSWERS, Weights.PRESS_GOES_NOWHERE)) {
            return;
        }
        if (!moving(room)) {
            diaries.get(room.number).wantsNothing();
        }
        pauseRuns(room, press);
    }

    void pauseRuns(EveningRoom room, long press) {
        if (!moving(room)) {
            ran(room, press, RoomEvent.Did.NOTHING);
            return;
        }
        ran(room, press, RoomEvent.Did.PAUSED);
        room.doing = EveningRoom.radio(room.address)
                && chance(Draw.ANSWERS, Weights.PAUSE_LEAVES_A_RADIO_STOPPED) ? STOPPED : PAUSED;
        room.opening = false;
        report(room, chance(Draw.REPORTS, Weights.DECK_PAUSE_REPORT_LOST));
    }

    void report(EveningRoom room, boolean lost) {
        if (lost) {
            room.reportLost();
        } else {
            room.report(stationAlive(room), t);
        }
    }

    void play(EveningRoom room) {
        trace(room, "deck play");
        long press = press(room, true);
        if (!room.reachable || chance(Draw.ANSWERS, Weights.PRESS_GOES_NOWHERE)) {
            return;
        }
        playRuns(room, press, chance(Draw.ANSWERS, Weights.PLAY_TIMES_OUT));
    }

    void playRuns(EveningRoom room, long press, boolean timesOut) {
        if (room.address == Address.EMPTY) {
            // Play on a speaker with nothing loaded fails with 701 (docs/STEP-4.md, fault-701.xml): nothing ran.
            trace(room, "refused: it holds nothing");
            return;
        }
        ran(room, press, RoomEvent.Did.PLAYED);
        if (sounding(room)) {
            diaries.get(room.number).heardAtThePress();
        }
        long load = room.plainPlay(EveningRoom.at(t), t);
        if (timesOut) {
            overUnseenPause(room);
        }
        room.answered(load, timesOut ? Restore.Delivery.UNSURE : Restore.Delivery.ANSWERED, false, t);
        if (!timesOut && room.doing != PLAYING) {
            if (EveningRoom.radio(room.address)) {
                room.opening = true;
                room.openFrom = t;
                room.doing = TRANSITIONING;
            } else {
                room.doing = PLAYING;
            }
            room.report(stationAlive(room), t);
        }
    }

    void toggle(EveningRoom room) {
        boolean pauses = room.said == PLAYING || room.said == TRANSITIONING;
        trace(room, "play-or-pause, shown " + (pauses ? "playing" : "quiet"));
        long press = press(room, !pauses, true);
        room.tell(new RoomEvent.Waiting(true), t);
        advance(next(Draw.ANSWERS, Weights.TOGGLE_QUEUED_FOR));
        room.tell(new RoomEvent.Waiting(false), t);
        if (room.leader != room.number || !room.reachable) {
            return;
        }
        if (moving(room)) {
            pauseRuns(room, press);
        } else {
            playRuns(room, press, chance(Draw.ANSWERS, Weights.TOGGLED_PLAY_TIMES_OUT));
        }
    }

    /**
     * Draws whether, and when, a leaving's own STOPPED is told (see {@link EveningRoom#regroups}), and tells the
     * diaries where section 21 lets the leaving silence more than the leaver.
     */
    int leftStop(EveningRoom leaver, EveningRoom heir, boolean sounded, boolean stays) {
        int stop = next(Draw.LEAVE_STOP, Weights.LEAVE_STOP_TOLD);
        if (stop == 1 && !moving(heir)) {
            diaries.get(heir.number).leadersStopMayHold(t);
        }
        if (sounded) {
            diaries.get(heir.number).tookOverMoving(t);
        }
        // The room that keeps the debt of a split pair, if its STOPPED reaches the service at all.
        if (stays && !sounded && (leaver.reachable || stop != 0)) {
            diaries.get(leaver.number).leadersStopMayHold(t);
        }
        return stop;
    }

    void move(EveningRoom room) {
        if (!room.reachable || !sounding(room) || !EveningRoom.direct(room.address)) {
            return;
        }
        Address target = EveningRoom.key(room.address).equals("radio") ? Address.RADIO_RELAY : Address.SECOND_RELAY;
        boolean timesOut = chance(Draw.ANSWERS, Weights.MOVE_TIMES_OUT);
        trace(room, "moved to the relay" + (timesOut ? ", times out" : ""));
        diaries.get(room.number).anew(false);
        long load = room.sent(By.MOVE, target, RoomFacts.NEVER, t);
        if (timesOut) {
            lands(room, target);
            room.answered(load, Restore.Delivery.UNSURE, false, t);
            return;
        }
        diaries.get(room.number).failed(Excuses.MOVED);
        overtake(room, target);
        room.address = target;
        room.doing = TRANSITIONING;
        room.opening = true;
        room.openFrom = t;
        room.answered(load, Restore.Delivery.ANSWERED, false, t);
        room.report(stationAlive(room), t);
    }
}
