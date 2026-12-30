package org.gregochr.home.sonos.command;

import java.util.Objects;
import java.util.Set;

import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.evening.Evening.Address;

/**
 * What HAPPENED in one room, written by a story from the steps it takes and never read from the code's records
 * (version 3, section 11): the presses, the sounds, the stops and the sends. The three checks are asked of it.
 */
final class Diary extends Checks {

    /** By when a load on the relay with a listener is due (section 2). */
    private static final long DUE = 10;

    /** How long after the last thing that allows one a load may still go out. */
    static final long OWED_FOR = 600;
    Diary(Set<String> excused) {
        super(excused);
    }

    /** From here until our station is next heard or asked for, check 4's verdict has this explanation. */
    void excuseSilence(String why) {
        silenceExcuse = why;
    }

    /** One of the three things check 1 names. */
    void allowed(long second) {
        allow = Math.max(allow, second);
        restores = 0;
    }

    /** What is wanted, to give back if the play that changed it never arrives. */
    record Wanted(long at, String key, int reached, long askedAt, String excuse) {
        /** Whether it is the same asking: what excuses a silence is no part of it. */
        boolean same(Wanted other) {
            return at == other.at && Objects.equals(key, other.key) && reached == other.reached
                && askedAt == other.askedAt;
        }
    }

    Wanted asWanted() {
        return new Wanted(wantedAt, wanted, reached, askedAt, silenceExcuse);
    }

    void wantsAsBefore(Wanted was) {
        wantedAt = was.at();
        wanted = was.key();
        reached = was.reached();
        askedAt = was.askedAt();
        silenceExcuse = was.excuse();
    }

    /** Our station of this key sounds, or is asked for. */
    void wants(long second, String key) {
        lastAsked = key;
        wantedAt = second;
        wanted = key;
        reached = 0;
        silenceExcuse = null;
    }

    /** The deck asked for the station of this key, to be loaded at this address. */
    void asks(long second, String key, Address on) {
        wants(second, key);
        askedAt = second;
        if (press != null) {
            press.on = on;
        }
    }

    /** Our station of this key sounds: it is what is wanted, unless another was asked for since it began to. */
    void hears(long second, String key) {
        if (!key.equals(sounding) || second - soundedAt > 1) {
            sounding = key;
            soundingSince = second;
        }
        soundedAt = second;
        // Over a standing silence a sound renews a wish, but makes none.
        if (wanted == null && silence(press, last(second, true))) {
            return;
        }
        if (key.equals(wanted) || askedAt == UNKNOWN || soundingSince > askedAt) {
            wants(second, key);
        }
    }


    /** A restore that really reached the speaker: what it asked for has its time to open. */
    void reached(long second) {
        reached++;
        reachedAt = second;
    }

    /** The station check 4 waits to hear, or null. */
    String wanted() {
        return wanted;
    }






    /**
     * Our station sounds at this address; a load is HEARD only at the address it loaded, and on the relay only by a
     * listener that connected since the press, or once the load is due (section 1, SOUND).
     */
    void sounds(long second, Address address, long connected) {
        allowed(second);
        trouble = null;
        if (press != null && (press.on == null || press.on == address)
                && (EveningRoom.direct(address) || connected >= press.at || second - press.at >= DUE)) {
            press.heard = true;
        }
    }

    /** Choosing the very station that is owed leaves the wish as it is; choosing anything else ends it. */
    void choseWhatDoesNotOpen(String key) {
        if (!key.equals(wanted)) {
            wantsNothing();
        }
    }

    /** It stops asking for a reason that is not a person's act: counted, if it would still have asked. */
    void wantsNothing(String why, long second) {
        if (!notAskedFor(second)) {
            excused.add(why);
        }
        wantsNothing();
    }

    /** A plain play ran on a room that has sound: it is heard at the press (section 2). */
    void heardAtThePress() {
        if (press != null) {
            press.heard = true;
        }
    }

    void pressed(long second, boolean music) {
        staleQuiet &= !music;
        press = new DiaryPress(second, music);
    }

    /** Whether our station of this key is still waited for: wanted, not excused silent, and not heard since. */
    boolean owes(String key, long second) {
        return silenceExcuse == null && key.equals(wanted) && second - wantedAt <= OWED_FOR
            && (!key.equals(sounding) || soundedAt < wantedAt);
    }

    /** The command of the last press ran. */
    void ran(long second, boolean music) {
        if (press == null) {
            return;
        }
        press.since = second;
        press.music = music;
        press.ran = true;
        if (music) {
            allowed(second);
        }
    }

    Act acted(Kind kind, long second, long knownAt, Address address, Doing doing, String excuse) {
        Act act = new Act(kind, second, knownAt, address, doing);
        act.excuse = excuse;
        staleQuiet &= kind != Kind.START;
        acts.add(act);
        if (kind == Kind.STOP && press != null) {
            press.stops++;
        }
        return act;
    }

    void failed(String what) {
        trouble = Excuses.Trouble.failure(what);
    }

    void cutOff(String what, long second) {
        trouble = Excuses.Trouble.cutOff(what, second);
    }

    void outOfReach(String what, long second) {
        trouble = Excuses.Trouble.outOfReach(what, second);
    }

    boolean theirs(Address address) {
        return Excuses.theirs(address, lastAsked);
    }

    /** Why a stop made and told now is nobody's by design, or null. */
    String excuseNow(Address address) {
        return trouble != null && trouble.explains(theirs(address)) ? trouble.what() : null;
    }

    void lost(Kind kind, long second, Address address, Doing doing, String excuse) {
        acted(kind, second, UNKNOWN, address, doing, excuse);
    }

    /**
     * The run is killed: a silence pressed that never reached the speaker, which still plays, is in no run's memory.
     */
    void killed(boolean moving) {
        if (Excuses.forgottenByAKill(press, moving)) {
            press.forgotten = Excuses.FORGOTTEN_BY_A_KILL;
        }
    }

    /** Whether the one stop after the last press can be undone no more. */
    boolean quickStopGone(long second) {
        return Excuses.quickStopGone(press, second);
    }

    /** A speaker that no longer shows what was done at it can't be read for it any more. */
    void shows(long second, Address address, Doing doing) {
        for (Act act : acts) {
            if (Excuses.goneUnseen(act, second, address, doing)) {
                act.excuse = Excuses.LOST_ACT_GONE;
            }
        }
        if (doing == Doing.STOPPED && press != null) {
            press.stopped = true;
        }
    }

    /** The report that would have told of it now is thrown away: only a read can tell of it. */
    void notTold(Act act) {
        if (!act.byRead) {
            act.knownAt = UNKNOWN;
        }
        act.copies.forEach(this::notTold);
    }

    /** A read found the room like this. */
    void read(long second, Doing doing) {
        read(second, second, doing, true);
    }

    /**
     * A read that looked at {@code looked} and is told at {@code second} found the room like this; {@code fresh} says
     * no load has been answered since the look.
     */
    void read(long second, long looked, Doing doing, boolean fresh) {
        for (Act act : acts) {
            // Its report may still be on its way: a read finds it before that.
            foundWhenDue(act, second, looked, doing);
            boolean unfound = act.at <= looked && act.knownAt > second && act.doing == doing
                && (act.excuse == null || doing != Doing.STOPPED);
            if (!unfound) {
                continue;
            }
            if (doing == Doing.STOPPED) {
                act.excuse = Excuses.stopRead(trouble, theirs(act.address), act.at, movingSeen, act.excuse);
            }
            act.knownAt = second;
            act.byRead = true;
        }
        if (fresh && (doing == Doing.PLAYING || doing == Doing.TRANSITIONING)) {
            movingSeen = true;
        }
    }

    /** A read in the second its report was due finds an act too. */
    private static void foundWhenDue(Act act, long second, long looked, Doing doing) {
        act.byRead |= act.at <= looked && act.knownAt == second && act.doing == doing;
    }

    /** The speaker check of this room was answered (section 17). */
    void checked(long second) {
        checks.add(second);
    }

    /** Whether the room was paused by a person whose report was lost and that no read has found. */
    boolean pausedUnseen() {
        return acts.stream().anyMatch(act -> act.kind == Kind.PAUSE && act.knownAt == UNKNOWN);
    }



    /** This room takes over from another, which leaves: the group's wish as it is, of all else the later. */
    void heirOf(Diary leaver) {
        if (leaver.allow > allow) {
            allow = leaver.allow;
            restores = leaver.restores;
        }
        leaver.acts.forEach(act -> acts.add(act.copy()));
        if (leaver.press != null && (press == null || leaver.press.at > press.at)) {
            press = leaver.press;
        }
        // A regrouping breaks the stretch the world could play in (section 11, check 4).
        ableSince = UNKNOWN;
        if (trouble == null) {
            trouble = leaver.trouble;
        }
        // What either was seen to do since the last answer to a load, the group did.
        movingSeen |= leaver.movingSeen;
        // A member keeps no wish that its group has given up.
        wantsAsBefore(leaver.asWanted());
    }

    /** A room that leaves a group it had joined keeps the group's record. */
    void copyOf(Diary group) {
        acts.clear();
        press = null;
        allow = 0;
        wantsNothing();
        wantedAt = -UNKNOWN / 2;
        heirOf(group);
    }

}
