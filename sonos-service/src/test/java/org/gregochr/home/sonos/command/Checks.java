package org.gregochr.home.sonos.command;

import static org.gregochr.home.sonos.command.Restore.Doing.PLAYING;

import java.util.NavigableSet;
import java.util.Set;

import org.gregochr.home.sonos.evening.Evening.Address;

/**
 * The four checks of version 3, section 11. Nothing else is here: a change to this file counts only once the reviewer
 * has signed it off (section 16).
 */
abstract class Checks extends DiaryState {

    /** How long a debt lasts, and so does what was asked for. */
    static final long OWED_FOR = 600;
    /** A lost listener is judged 30 s after it went, and the debt's age starts there. */
    static final long JUDGED_LATE = 30;

    Checks(Set<String> excused) {
        super(excused);
    }

    /**
     * A restore goes out: what is wrong with it, or null.
     *
     * @param arrived whether it may have reached the speaker
     * @param closing whether it is shutdown's
     * @param playingSent when each report that the room plays, still on its way, was sent
     */
    String restore(long second, boolean arrived, boolean closing, NavigableSet<Long> playingSent) {
        String wrong = late(second);
        String quiet = afterQuiet(second, playingSent);
        // The one stop it undoes is no silence any more: this restore's own later tries are allowed too.
        for (Act undoing : new Act[] {latest(second), last(second, true)}) {
            if (quickStop(press, undoing)) {
                undoing.undone = true;
            }
        }
        if (press != null && press.stopped) {
            press.used = true;
        }
        // Shutdown's one load may come after the five (section 8: "after 5 tries unless closing").
        boolean endless = arrived && ++restores > (closing ? 6 : 5);
        if (wrong == null) {
            wrong = staleQuiet ? "check 2: a restore after the one silence of a stale call, no play since" : quiet;
        }
        return wrong == null && endless ? "check 3: restore " + restores + " since anything allowed one" : wrong;
    }

    /** Check 1. */
    private String late(long second) {
        if (second - allow <= OWED_FOR + JUDGED_LATE) {
            return null;
        }
        return "check 1: " + (second - allow) + " s since anything allowed a load";
    }

    /** Check 2: what is known says silence, and no excuse explains it; else what only the story knows. */
    private String afterQuiet(long second, NavigableSet<Long> playingSent) {
        Act act = latest(second);
        if (silence(press, act) && !quickStop(press, act)) {
            boolean pressed = act == null || press != null && act.at <= press.since;
            if (pressed && press.forgotten != null) {
                excused.add(press.forgotten);
                press = null;
            } else if (!pressed && act.excuse != null) {
                excused.add(act.excuse);
                acts.remove(act);
            } else if (stillOnItsWay(playingSent, pressed ? press.since : act.at)) {
                excused.add(Excuses.STILL_ON_ITS_WAY);
            } else {
                return "check 2: after " + (pressed ? "a silence pressed" : act.kind + " at the speaker");
            }
            return null;
        }
        return unseen(second, act);
    }

    /** Whether a report that it played explains the silence: none, if a check was answered between it and the act. */
    private boolean stillOnItsWay(NavigableSet<Long> sent, long actAt) {
        // One sent after the act explains no silence before it; the same second is near enough.
        Long last = sent.floor(actAt);
        return last != null && checks.subSet(last, true, actAt, false).isEmpty();
    }

    /** What only the story knows says silence: a fault unless there is a name for why it could not be known. */
    private String unseen(long second, Act known) {
        Act done = last(second, true);
        if (done != known && silence(press, done) && !quickStop(press, done)) {
            if (done.excuse == null) {
                return "check 2: after a silence nothing has read";
            }
            excused.add(done.excuse);
            acts.remove(done);
        }
        return null;
    }


    /** Keeps the present stretch of silence the world had no part in; whether one is running. */
    private boolean silentAndAble(long second, boolean running, long opening) {
        if (!running) {
            ableSince = UNKNOWN;
            return false;
        }
        if (ableSince == UNKNOWN) {
            ableSince = second;
            slowest = 0;
        }
        slowest = Math.max(slowest, opening);
        return true;
    }

    /**
     * Check 4, not forgotten, asked each second: {@code able} says the world could play the wanted station now, and
     * {@code audible} whether anything comes out of the room, {@code opening} how long a station needs to open.
     */
    String forgotten(long second, boolean able, boolean audible, long opening) {
        // The stretch is of silence the world had no part in.
        if (!silentAndAble(second, able && !audible, opening)) {
            return null;
        }
        if (notAskedFor(second) || tooSoon(second)) {
            return null;
        }
        if (silenceExcuse != null) {
            excused.add(silenceExcuse);
            staleQuiet |= silenceExcuse.startsWith(Excuses.STALE);
            wantsNothing();
            return null;
        }
        String found = "check 4: forgotten, silent " + (second - wantedAt) + " s after it sounded or was asked for";
        wanted = null;
        return found;
    }

    /** Whether no music is waited for: none wanted, or too long ago, or quiet chosen, or tried often enough. */
    boolean notAskedFor(long second) {
        return wanted == null || second - wantedAt > OWED_FOR || press != null && !press.music
                || silence(press, latest(second)) || reached >= 5;
    }

    /** Whether the silence has not yet lasted: no long wait may hold back a first try, so with none gone out, 60 s. */
    private boolean tooSoon(long second) {
        long patience = restores == 0 ? 60 : 210;
        return second - Math.max(ableSince, wantedAt) < patience + slowest
                || reachedAt != UNKNOWN && second - reachedAt <= slowest;
    }

    /** Whether the last intent, of this press (or none) and what was done at the speaker, is silence. */
    static boolean silence(DiaryPress press, Act act) {
        if (act != null && (press == null || act.at > press.since)) {
            return act.kind != Kind.START && !act.undone;
        }
        return press != null && !press.music;
    }

    /** Whether this stop is the one that may be undone. */
    static boolean quickStop(DiaryPress press, Act act) {
        return act != null && act.kind == Kind.STOP && press != null && press.music && press.ran && !press.heard
            && !press.used && press.stops == 1 && act.at >= press.at && act.at - press.at <= 30;
    }

    /** For check 4: whether the world could play what is waited for. */
    static boolean able(HouseholdWorld world, EveningRoom room, Diary diary) {
        boolean taking = !room.refuses && !room.sendFails && !room.sendTimesOut && !room.sendsTimeOutTaken;
        return room.reachable && taking && world.t - world.regroupedAt > 0
            && (diary.wanted() == null || world.alive.get(diary.wanted()));
    }

    /** For check 4: whether anything at all comes out of the room. */
    static boolean audible(HouseholdWorld world, EveningRoom room) {
        return room.doing == PLAYING && (world.sounding(room) || !EveningRoom.radio(room.address)
            && room.address != Address.EMPTY);
    }
}
