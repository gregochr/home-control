package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.evening.Evening.Address;

/**
 * What HAPPENED in one room, written by a story from the steps it takes and never read from the code's records
 * (version 3, section 11): the presses, the sounds, the stops and the sends. The three checks are asked of it.
 */
final class Diary {

    /** How long after the last thing that allows one a load may still go out. */
    static final long OWED_FOR = 600;
    /** A lost listener is judged 30 s after it went, and the debt's age starts there. */
    static final long JUDGED_LATE = 30;
    /** By when a load on the relay with a listener is due (section 2). */
    private static final long DUE = 10;
    /** The start of the name of the one silence a stale call is excused. */
    static final String STALE = "a timed-out call lands";
    private static final long UNKNOWN = Long.MAX_VALUE;

    /** What a person can do at the speaker. */
    enum Kind { PAUSE, STOP, START }

    /** A music or silence press; {@code since} is when it ran, else when it was pressed. */
    private static final class Press {
        private final long at;
        private long since;
        private boolean music;
        private boolean ran;
        private boolean heard;
        private boolean stopped;
        private boolean used;
        private int stops;
        /** The address it loaded, or null for a play of what the room holds. */
        private Address on;
        /** Why a silence that never reached the speaker is one the service no longer has, or null. */
        private String forgotten;

        Press(long at, boolean music) {
            this.at = at;
            this.since = at;
            this.music = music;
        }
    }

    private long allow;
    private int restores;
    private Press press;
    private final List<Act> acts = new ArrayList<>();
    /** What happened since the room last sounded that makes a stop nobody's by design, or null. */
    String trouble;
    /** When a trouble began that excuses only a lost stop from before it (section 11); else never. */
    private long lostBefore = UNKNOWN;
    /** Whether that trouble is a spell out of reach: a failure of ours too, but only on an address of ours. */
    private boolean spell;
    /** The music owed to the ear, for check 4: when our station last sounded or was asked for, and which. */
    private long wantedAt = -UNKNOWN / 2;
    private String wanted;
    /** The station asked for last, still the debt's once someone has said silence. */
    private String lastAsked;
    private long ableSince = UNKNOWN;
    private int reached;
    private long reachedAt = UNKNOWN;
    /** When a station was last asked for by name, and since when the one that sounds has. */
    private long askedAt = UNKNOWN;
    private String sounding;
    private long soundingSince;
    private long soundedAt = UNKNOWN;
    /** The longest a station has needed to open in the present stretch. */
    private long slowest;
    /** Whether the room has been seen moving since the last answer to a load. */
    boolean movingSeen;
    long answerSeq;
    /** What the story was excused, by name: each name is one verdict a check did not give. */
    private final Set<String> excused;
    /** Why silence now, should check 4 find it, is not to be held against the service; or null. */
    private String silenceExcuse;
    /** Whether a stale call's one silence has been given: quiet, then, until play is pressed. */
    private boolean staleQuiet;

    /** The addresses of this speaker that have a timed-out call still unanswered, with when each was sent. */
    private final Map<Address, Long> calls = new EnumMap<>(Address.class);

    Diary(Set<String> excused) {
        this.excused = excused;
    }

    /** A call to load this address has ended without an answer. */
    void timedOut(long second, Address address) {
        calls.put(address, second);
    }

    /** The address is used up (section 2): answered again, seen playing, landed on, or swapped quietly. */
    void usedUp(Address address) {
        calls.remove(address);
    }

    void usedUp() {
        calls.clear();
    }

    /**
     * Whether a person's stop here reads as a call landing (section 11, the other direction of the late call): once
     * per call, as that uses the address up. A call counts for 10 minutes.
     */
    boolean readsAsALanding(long second, Address address) {
        Long sent = calls.remove(address);
        return sent != null && second - sent < OWED_FOR;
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
    record Wanted(long at, String key, int reached, long askedAt) {
    }

    Wanted asWanted() {
        return new Wanted(wantedAt, wanted, reached, askedAt);
    }

    void wantsAsBefore(Wanted was) {
        wantedAt = was.at();
        wanted = was.key();
        reached = was.reached();
        askedAt = was.askedAt();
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
        if (key.equals(wanted) || askedAt == UNKNOWN || soundingSince > askedAt) {
            wants(second, key);
        }
    }

    /** A person stopped it or chose something else, or nothing was ever wanted. */
    void wantsNothing() {
        wanted = null;
        silenceExcuse = null;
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

    /** This room takes what the other wants, if that is the newer. */
    private void wantsAs(Diary other) {
        if (other.wantedAt > wantedAt) {
            wantedAt = other.wantedAt;
            wanted = other.wanted;
            reached = other.reached;
            askedAt = other.askedAt;
            silenceExcuse = other.silenceExcuse;
        }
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
            staleQuiet |= silenceExcuse.startsWith(STALE);
            wantsNothing();
            return null;
        }
        String found = "check 4: forgotten, silent " + (second - wantedAt) + " s after it sounded or was asked for";
        wanted = null;
        return found;
    }

    /** Whether no music is waited for: none wanted, or too long ago, or quiet chosen, or tried often enough. */
    private boolean notAskedFor(long second) {
        return wanted == null || second - wantedAt > OWED_FOR || press != null && !press.music
                || silence(latest(second)) || reached >= 5;
    }

    /** Whether the silence has not yet lasted: no long wait may hold back a first try, so with none gone out, 60 s. */
    private boolean tooSoon(long second) {
        long patience = restores == 0 ? 60 : 210;
        return second - Math.max(ableSince, wantedAt) < patience + slowest
                || reachedAt != UNKNOWN && second - reachedAt <= slowest;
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

    void pressed(long second, boolean music) {
        staleQuiet &= !music;
        press = new Press(second, music);
    }

    /** Whether our station of this key is still waited for: wanted, and not heard since it was. */
    boolean owes(String key, long second) {
        return key.equals(wanted) && second - wantedAt <= OWED_FOR && (!key.equals(sounding) || soundedAt < wantedAt);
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

    void acted(Kind kind, long second, long knownAt, Address address, Doing doing, String excuse) {
        Act act = new Act(kind, second, knownAt, address, doing);
        act.excuse = excuse;
        staleQuiet &= kind != Kind.START;
        acts.add(act);
        if (kind == Kind.STOP && press != null) {
            press.stops++;
        }
    }

    /** A failure of ours: it excuses a stop from then until a restore is answered. */
    void failed(String what) {
        trouble = what;
        lostBefore = UNKNOWN;
        spell = false;
    }

    /** A new run: it excuses only a lost stop made before it that no read had found. */
    void cutOff(String what, long second) {
        trouble = what;
        lostBefore = second;
        spell = false;
    }

    /**
     * A spell out of reach: a lost stop from before it, and a stop on an address of ours or an empty one until the
     * room has sound or a restore is answered, which can't be told from the dead connection running out.
     */
    void outOfReach(String what, long second) {
        cutOff(what, second);
        spell = true;
    }

    private boolean excusable(Address address) {
        return lostBefore == UNKNOWN || spell && !theirs(address);
    }

    /**
     * Whether what is at this address after a spell was chosen by someone (section 3): not empty, not a relay of ours,
     * and not the own address of the station asked for.
     */
    boolean theirs(Address address) {
        return address != Address.EMPTY && !EveningRoom.relay(address)
            && !(EveningRoom.direct(address) && EveningRoom.key(address).equals(lastAsked));
    }

    /** Why a stop made and told now is nobody's by design, or null. */
    String excuseNow(Address address) {
        return excusable(address) ? trouble : null;
    }

    void lost(Kind kind, long second, Address address, Doing doing, String excuse) {
        acted(kind, second, UNKNOWN, address, doing, excuse);
    }

    /**
     * The run is killed: a silence pressed that never reached the speaker, which still plays, is in no run's memory.
     */
    void killed(boolean moving) {
        if (press != null && !press.music && !press.ran && moving) {
            press.forgotten = "a silence that never reached the speaker, forgotten by a run that was killed";
        }
    }

    /** Whether the one stop after the last press can be undone no more. */
    boolean quickStopGone(long second) {
        return press != null && press.music && (press.used || second - press.at > 30);
    }

    /** A speaker that no longer shows what was done at it can't be read for it any more. */
    void shows(long second, Address address, Doing doing) {
        for (Act act : acts) {
            if (act.knownAt > second && act.excuse == null && (act.address != address || act.doing != doing)) {
                act.excuse = "unknowable: a lost act, gone before it was seen";
            }
        }
        if (doing == Doing.STOPPED && press != null) {
            press.stopped = true;
        }
    }

    /** Why a stop now read is one no service could be held to, or what was said of it before. */
    private String stopReadExcuse(Act act) {
        if (trouble != null && (excusable(act.address) || act.at <= lostBefore)) {
            // To a read this could as well be what the trouble does to a speaker: it can't tell.
            return "unknowable: a stop read after " + trouble;
        }
        return movingSeen ? act.excuse : "unknowable: a stop never seen moving since the answer";
    }

    /** A read found the room like this. */
    void read(long second, Doing doing) {
        for (Act act : acts) {
            // Its report may still be on its way: a read finds it before that.
            boolean unfound = act.knownAt > second && act.doing == doing
                && (act.excuse == null || doing != Doing.STOPPED);
            if (!unfound) {
                continue;
            }
            if (doing == Doing.STOPPED) {
                act.excuse = stopReadExcuse(act);
            }
            act.knownAt = second;
        }
        if (doing == Doing.PLAYING || doing == Doing.TRANSITIONING) {
            movingSeen = true;
        }
    }

    /** Whether the room was paused by a person whose report was lost and that no read has found. */
    boolean pausedUnseen() {
        return acts.stream().anyMatch(act -> act.kind == Kind.PAUSE && act.knownAt == UNKNOWN);
    }

    private Act latest(long now) {
        return last(now, false);
    }

    /** The last thing done at the speaker that is known of, or with {@code untold} the last that was done. */
    private Act last(long now, boolean untold) {
        Act last = null;
        for (Act act : acts) {
            if ((untold || act.knownAt <= now) && (last == null || act.at >= last.at)) {
                last = act;
            }
        }
        return last;
    }

    private boolean silence(Act act) {
        if (act != null && (press == null || act.at > press.since)) {
            return act.kind != Kind.START && !act.undone;
        }
        return press != null && !press.music;
    }

    private boolean quickStop(Act act) {
        return act != null && act.kind == Kind.STOP && press != null && press.music && press.ran && !press.heard
            && !press.used && press.stops == 1 && act.at >= press.at && act.at - press.at <= 30;
    }

    /**
     * A restore goes out: what is wrong with it, or null.
     *
     * @param arrived whether it may have reached the speaker
     * @param closing whether it is shutdown's
     * @param playingUntold whether a report that the room plays is still on its way
     */
    String restore(long second, boolean arrived, boolean closing, boolean playingUntold) {
        String wrong = late(second);
        String quiet = afterQuiet(second, playingUntold);
        // The one stop it undoes is no silence any more: this restore's own later tries are allowed too.
        for (Act undoing : new Act[] {latest(second), last(second, true)}) {
            if (quickStop(undoing)) {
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
    private String afterQuiet(long second, boolean playingUntold) {
        Act act = latest(second);
        if (silence(act) && !quickStop(act)) {
            boolean pressed = act == null || press != null && act.at <= press.since;
            if (pressed && press.forgotten != null) {
                excused.add(press.forgotten);
                press = null;
            } else if (!pressed && act.excuse != null) {
                excused.add(act.excuse);
                acts.remove(act);
            } else if (playingUntold) {
                excused.add("unknowable: the report that it played is still on its way");
            } else {
                return "check 2: after " + (pressed ? "a silence pressed" : act.kind + " at the speaker");
            }
            return null;
        }
        return unseen(second, act);
    }

    /** What only the story knows says silence: a fault unless there is a name for why it could not be known. */
    private String unseen(long second, Act known) {
        Act done = last(second, true);
        if (done != known && silence(done) && !quickStop(done)) {
            if (done.excuse == null) {
                return "check 2: after a silence nothing has read";
            }
            excused.add(done.excuse);
            acts.remove(done);
        }
        return null;
    }

    /** This room takes over from another, which leaves: of each, the later. */
    void heirOf(Diary leaver) {
        if (leaver.allow > allow) {
            allow = leaver.allow;
            restores = leaver.restores;
        }
        acts.addAll(leaver.acts);
        if (leaver.press != null && (press == null || leaver.press.at > press.at)) {
            press = leaver.press;
        }
        // A regrouping breaks the stretch the world could play in (section 11, check 4).
        ableSince = UNKNOWN;
        if (trouble == null) {
            trouble = leaver.trouble;
            lostBefore = leaver.lostBefore;
            spell = leaver.spell;
        }
        wantsAs(leaver);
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
