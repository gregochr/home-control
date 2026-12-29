package org.gregochr.home.sonos.command;

import static org.gregochr.home.sonos.command.Restore.Doing.PLAYING;
import static org.gregochr.home.sonos.command.Restore.Doing.STOPPED;
import static org.gregochr.home.sonos.command.Restore.Doing.TRANSITIONING;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.sonos.evening.Evening.Address;

/** What the speakers of a random story do of themselves. */
abstract class HouseholdSpeakers extends HouseholdWorld {

    /** A station that has opened on its own address and will stop by itself. */
    private record Stopping(Address address, long due) {
    }

    private final Map<EveningRoom, Stopping> stopping = new HashMap<>();
    /** When a speaker that came back still opening is through with it. */
    final Map<EveningRoom, Long> settling = new HashMap<>();

    HouseholdSpeakers(long seed, Set<String> excused, StringBuilder log) {
        super(seed, excused, log);
    }

    @Override
    void speaks(EveningRoom room) {
        opens(room);
        stops(room);
        settles(room);
        starves(room);
    }

    /** A speaker fetching a dead station itself plays its buffer out, or gives up opening it, then stops. */
    private void starves(EveningRoom room) {
        if (room.reachable && EveningRoom.direct(room.address)
                && (room.doing == PLAYING || room.doing == TRANSITIONING) && !stationAlive(room)
                && t - diedAt.get(EveningRoom.key(room.address)) >= EveningRoom.BUFFER) {
            starvesInTheDiary(room, diaries.get(room.number));
            room.doing = STOPPED;
            room.opening = false;
            room.report(false, t);
        }
    }

    /** What a station dying under a speaker is, to the story. */
    private void starvesInTheDiary(EveningRoom room, Diary diary) {
        // Seen opening after a restore, this stop can't be told from a person's (N4).
        if (room.restored && !diary.movingSeen && diary.quickStopGone(t)) {
            diary.excuseSilence("a station dead after a press whose quick stop is used up, nothing seen moving");
        } else if (room.restored && room.said != STOPPED) {
            diary.excuseSilence("a station dead under a restore that was seen opening");
        }
        if (diary.theirs(room.address)) {
            // Something chosen that stops by itself is their silence, after a spell (section 3).
            diary.wantsNothing();
        }
    }

    private void opens(EveningRoom room) {
        boolean due = room.opening && room.reachable && !room.refuses && t - room.openFrom >= slow;
        if (!due || !stationAlive(room)) {
            return;
        }
        room.opening = false;
        boolean selfStop = drawsSelfStop(room);
        if (selfStop && chance(Draw.SELF_STOP, 2)) {
            stopsByItself(room);
        } else if (!EveningRoom.relay(room.address) || !room.cantReach) {
            room.connect(true, t);
            room.doing = PLAYING;
            room.report(true, t);
            if (selfStop) {
                stopping.put(room, new Stopping(room.address, t + 1 + next(Draw.SELF_STOP, 10)));
            }
        }
    }

    /** About one load in a hundred, assumed: only on its own address, where the speaker alone knows it ended. */
    private boolean drawsSelfStop(EveningRoom room) {
        return EveningRoom.direct(room.address)
            && (aim == Aim.SELF_STOP ? !chance(Draw.SELF_STOP, 10) : chance(Draw.SELF_STOP, 100));
    }

    /** One that came back still opening ends playing, stopped or holding nothing. */
    private void settles(EveningRoom room) {
        Long due = settling.get(room);
        if (due == null || t < due || !room.reachable) {
            return;
        }
        settling.remove(room);
        if (room.doing != TRANSITIONING || room.opening) {
            return;
        }
        int ends = next(3);
        if (ends == 0 && (stationAlive(room) || !EveningRoom.radio(room.address))) {
            room.doing = PLAYING;
            room.connect(stationAlive(room), t);
        } else {
            room.doing = STOPPED;
            room.address = ends == 2 ? Address.EMPTY : room.address;
            if (diaries.get(room.number).theirs(room.address)) {
                // Back going on something that is not ours, its end is theirs (section 3).
                diaries.get(room.number).wantsNothing();
            }
        }
        trace(room, "settles " + room.doing + " " + room.address);
        room.report(stationAlive(room), t);
    }

    /** A station that played for a moment stops by itself, if the speaker is still on it. */
    private void stops(EveningRoom room) {
        Stopping due = stopping.get(room);
        if (due == null || t < due.due()) {
            return;
        }
        stopping.remove(room);
        if (room.reachable && room.address == due.address() && room.doing == PLAYING) {
            stopsByItself(room);
        }
    }

    private void stopsByItself(EveningRoom room) {
        trace(room, "the station stops by itself");
        room.doing = STOPPED;
        room.report(stationAlive(room), t);
        diaries.get(room.number).excuseSilence("a station that opens and stops by itself with a report");
    }
}
