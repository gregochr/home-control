package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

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

        Press(long at, boolean music) {
            this.at = at;
            this.since = at;
            this.music = music;
        }
    }

    /** A thing done at the speaker, and from when the service could know of it. */
    private static final class Act {
        private final Kind kind;
        private final long at;
        private long knownAt;
        private final Address address;
        private final Doing doing;

        Act(Kind kind, long at, long knownAt, Address address, Doing doing) {
            this.kind = kind;
            this.at = at;
            this.knownAt = knownAt;
            this.address = address;
            this.doing = doing;
        }
    }

    private long allow;
    private int restores;
    private Press press;
    private final List<Act> acts = new ArrayList<>();
    /** What happened since the room last sounded that makes a stop nobody's by design, or null. */
    String trouble;
    /** The music owed to the ear, for check 4: when our station last sounded or was asked for, and which. */
    private long wantedAt = -UNKNOWN / 2;
    private String wanted;
    private long ableSince = UNKNOWN;
    private int reached;
    /** The longest a station has needed to open in the present stretch. */
    private long slowest;
    /** Whether the room has been seen moving since the last answer to a load. */
    boolean movingSeen;
    long answerSeq;
    private final Map<String, Integer> counted;

    Diary(Map<String, Integer> counted) {
        this.counted = counted;
    }

    /** What falls outside a check is counted by name. */
    void count(String what) {
        counted.merge(what, 1, Integer::sum);
    }

    /** One of the three things check 1 names. */
    void allowed(long second) {
        allow = Math.max(allow, second);
        restores = 0;
    }

    /** What is wanted, to give back if the play that changed it never arrives. */
    record Wanted(long at, String key, int reached) {
    }

    Wanted asWanted() {
        return new Wanted(wantedAt, wanted, reached);
    }

    void wantsAsBefore(Wanted was) {
        wantedAt = was.at();
        wanted = was.key();
        reached = was.reached();
    }

    /** Our station of this key sounds, or is asked for. */
    void wants(long second, String key) {
        wantedAt = second;
        wanted = key;
        reached = 0;
    }

    /** A person stopped it or chose something else, or nothing was ever wanted. */
    void wantsNothing() {
        wanted = null;
    }

    /** A restore that really reached the speaker. */
    void reached() {
        reached++;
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
        }
    }

    /**
     * Check 4, not forgotten, asked each second: {@code able} says the world could play the wanted station now, and
     * {@code audible} whether anything comes out of the room, {@code opening} how long a station needs to open.
     */
    String forgotten(long second, boolean able, boolean audible, long opening) {
        // The stretch is of silence the world had no part in.
        if (!able || audible) {
            ableSince = UNKNOWN;
            return null;
        }
        if (ableSince == UNKNOWN) {
            ableSince = second;
            slowest = 0;
        }
        slowest = Math.max(slowest, opening);
        // No long wait may hold back a first try: with none gone out, a minute is all it has.
        long patience = restores == 0 ? 60 : 210;
        if (wanted == null || second - wantedAt > OWED_FOR || press != null && !press.music || silence(latest(second))
                || reached >= 5 || second - Math.max(ableSince, wantedAt) < patience + slowest) {
            return null;
        }
        String found = "check 4: forgotten, silent " + (second - wantedAt) + " s after it sounded or was asked for";
        wanted = null;
        return found;
    }

    void sounds(long second) {
        allowed(second);
        trouble = null;
        if (press != null) {
            press.heard = true;
        }
    }

    void pressed(long second, boolean music) {
        press = new Press(second, music);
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

    void acted(Kind kind, long second, long knownAt, Address address, Doing doing) {
        acts.add(new Act(kind, second, knownAt, address, doing));
        if (kind == Kind.STOP && press != null) {
            press.stops++;
        }
    }

    void lost(Kind kind, long second, Address address, Doing doing) {
        acted(kind, second, UNKNOWN, address, doing);
    }

    /** A speaker that no longer shows what was done at it can't be read for it any more. */
    void shows(Address address, Doing doing) {
        for (Act act : List.copyOf(acts)) {
            if (act.knownAt == UNKNOWN && (act.address != address || act.doing != doing)) {
                acts.remove(act);
                count("unknowable: gone before it was seen");
            }
        }
        if (doing == Doing.STOPPED && press != null) {
            press.stopped = true;
        }
    }

    /** A read found the room like this. */
    void read(long second, Doing doing) {
        for (Act act : acts) {
            if (act.knownAt != UNKNOWN || act.doing != doing) {
                continue;
            }
            if (doing == Doing.STOPPED && trouble != null) {
                // To a read this could as well be what the trouble does to a speaker: it can't tell.
                count("unknowable: a stop read after " + trouble);
                act.knownAt = UNKNOWN - 1;
            } else if (doing != Doing.STOPPED || movingSeen) {
                act.knownAt = second;
            } else {
                count("unknowable: stop never seen moving since the answer");
                act.knownAt = UNKNOWN - 1;
            }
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
        Act last = null;
        for (Act act : acts) {
            if (act.knownAt <= now && (last == null || act.at >= last.at)) {
                last = act;
            }
        }
        return last;
    }

    private boolean silence(Act act) {
        if (act != null && (press == null || act.at > press.since)) {
            return act.kind != Kind.START;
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
        if (press != null && press.stopped) {
            press.used = true;
        }
        // Shutdown's one load may come after the five (section 8: "after 5 tries unless closing").
        boolean endless = arrived && ++restores > (closing ? 6 : 5);
        if (wrong == null) {
            wrong = quiet;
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

    /** Check 2. */
    private String afterQuiet(long second, boolean playingUntold) {
        Act act = latest(second);
        if (!silence(act) || quickStop(act)) {
            return null;
        }
        if (playingUntold) {
            count("unknowable: the report that it played is still on its way");
            return null;
        }
        return "check 2: after " + (act != null && (press == null || act.at > press.since)
            ? act.kind + " at the speaker" : "a silence pressed");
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
        trouble = trouble == null ? leaver.trouble : trouble;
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

    static Map<String, Integer> counts() {
        return new TreeMap<>();
    }
}
