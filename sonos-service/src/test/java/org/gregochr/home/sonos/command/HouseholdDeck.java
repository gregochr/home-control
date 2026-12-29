package org.gregochr.home.sonos.command;

import static org.gregochr.home.sonos.command.Restore.Doing.PAUSED;
import static org.gregochr.home.sonos.command.Restore.Doing.PLAYING;
import static org.gregochr.home.sonos.command.Restore.Doing.STOPPED;
import static org.gregochr.home.sonos.command.Restore.Doing.TRANSITIONING;

import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.command.RoomEvent.By;
import org.gregochr.home.sonos.evening.Evening.Address;

/** What is asked of the service in a random story: presses on the deck, and the loads they bring. */
abstract class HouseholdDeck extends HouseholdWorld {

    HouseholdDeck(long seed, Map<String, Integer> counted, StringBuilder log) {
        super(seed, counted, log);
    }

    long press(EveningRoom room, boolean music) {
        Diary diary = diaries.get(room.number);
        boolean sounds = sounding(room);
        long press = room.tell(new RoomEvent.Press(music, music && sounds), t);
        diary.pressed(t, music);
        return press;
    }

    void ran(EveningRoom room, long press, RoomEvent.Did did) {
        room.book.tell(room.name(), press, new RoomEvent.PressRan(press, did), t);
        if (did != RoomEvent.Did.NOTHING) {
            Diary diary = diaries.get(room.number);
            diary.ran(t, did == RoomEvent.Did.PLAYED);
            // A play of the station's own address makes no debt (section 2): only its sound is then wanted.
            if (did == RoomEvent.Did.PLAYED && EveningRoom.relay(room.address)) {
                diary.wants(t, EveningRoom.key(room.address));
            } else {
                diary.wantsNothing();
            }
        }
    }

    void favourite(EveningRoom room) {
        Address target = one(RADIO);
        String answer = one(List.of("ANSWERED", "ANSWERED", "ANSWERED", "TIMES_OUT", "TIMES_OUT", "STOPPED"));
        trace(room, "favourite " + target + " " + answer);
        long press = press(room, true);
        if (!room.reachable) {
            return;
        }
        ran(room, press, RoomEvent.Did.PLAYED);
        diaries.get(room.number).wants(t, EveningRoom.key(target));
        long load = room.sent(By.PRESS, target, EveningRoom.at(t), t);
        if (answer.equals("TIMES_OUT")) {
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
    }

    void album(EveningRoom room) {
        if (!room.reachable) {
            return;
        }
        trace(room, "an album pressed");
        long press = press(room, true);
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
        if (!room.reachable || chance(5)) {
            return;
        }
        pauseRuns(room, press);
    }

    void pauseRuns(EveningRoom room, long press) {
        if (!moving(room)) {
            ran(room, press, RoomEvent.Did.NOTHING);
            return;
        }
        ran(room, press, RoomEvent.Did.PAUSED);
        room.doing = EveningRoom.radio(room.address) && chance(2) ? STOPPED : PAUSED;
        room.opening = false;
        report(room, chance(4));
    }

    void report(EveningRoom room, boolean lost) {
        if (!lost) {
            room.report(stationAlive(room), t);
        }
    }

    void play(EveningRoom room) {
        trace(room, "deck play");
        long press = press(room, true);
        if (!room.reachable || chance(5)) {
            return;
        }
        playRuns(room, press, chance(4));
    }

    void playRuns(EveningRoom room, long press, boolean timesOut) {
        ran(room, press, RoomEvent.Did.PLAYED);
        long load = room.plainPlay(EveningRoom.at(t), t);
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
        long press = press(room, !pauses);
        room.tell(new RoomEvent.Waiting(true), t);
        advance(random.nextInt(5));
        room.tell(new RoomEvent.Waiting(false), t);
        if (room.leader != room.number || !room.reachable) {
            return;
        }
        if (moving(room)) {
            pauseRuns(room, press);
        } else {
            playRuns(room, press, chance(5));
        }
    }

    void move(EveningRoom room) {
        if (!room.reachable || !sounding(room) || !EveningRoom.direct(room.address)) {
            return;
        }
        Address target = EveningRoom.key(room.address).equals("radio") ? Address.RADIO_RELAY : Address.SECOND_RELAY;
        boolean timesOut = chance(3);
        trace(room, "moved to the relay" + (timesOut ? ", times out" : ""));
        long load = room.sent(By.MOVE, target, RoomFacts.NEVER, t);
        if (timesOut) {
            lands(room, target);
            room.answered(load, Restore.Delivery.UNSURE, false, t);
            return;
        }
        diaries.get(room.number).trouble = "moved, nobody connected yet";
        overtake(room, target);
        room.address = target;
        room.doing = TRANSITIONING;
        room.opening = true;
        room.openFrom = t;
        room.answered(load, Restore.Delivery.ANSWERED, false, t);
        room.report(stationAlive(room), t);
    }
}
