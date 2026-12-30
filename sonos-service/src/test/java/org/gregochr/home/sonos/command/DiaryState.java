package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.List;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;


/** What a story's diary of one room holds; {@link Checks} judges by it and {@link Diary} writes it. */
abstract class DiaryState {

    static final long UNKNOWN = Long.MAX_VALUE;

    /** What a person can do at the speaker. */
    enum Kind { PAUSE, STOP, START }

    long allow;
    int restores;
    DiaryPress press;
    final List<Act> acts = new ArrayList<>();
    /** What happened since the room last sounded that makes a stop nobody's by design, or null. */
    Excuses.Trouble trouble;
    /** When this room took over a group that was moving, until the first read of it since; else never. */
    long tookOver = UNKNOWN;
    /** Whether the speaker has been out of reach since the room last sounded. */
    boolean wasAway;
    /** The music owed to the ear, for check 4: when our station last sounded or was asked for, and which. */
    long wantedAt = -UNKNOWN / 2;
    String wanted;
    /** The station asked for last, still the debt's once someone has said silence. */
    String lastAsked;
    long ableSince = UNKNOWN;
    int reached;
    long reachedAt = UNKNOWN;
    /** When a station was last asked for by name, and since when the one that sounds has. */
    long askedAt = UNKNOWN;
    String sounding;
    long soundingSince;
    long soundedAt = UNKNOWN;
    /** The longest a station has needed to open in the present stretch. */
    long slowest;
    /** Whether the room has been seen moving since the last answer to a load. */
    boolean movingSeen;
    long answerSeq;
    /** When speaker checks of this room were answered. */
    final NavigableSet<Long> checks = new TreeSet<>();
    /** What the story was excused, by name: each name is one verdict a check did not give. */
    final Set<String> excused;
    /** Why silence now, should check 4 find it, is not to be held against the service; or null. */
    String silenceExcuse;
    /** Whether a stale call's one silence has been given: quiet, then, until play is pressed. */
    boolean staleQuiet;

    DiaryState(Set<String> excused) {
        this.excused = excused;
    }

    Act latest(long now) {
        return last(now, false);
    }

    /** The last thing done at the speaker that is known of, or with {@code untold} the last that was done. */
    Act last(long now, boolean untold) {
        Act last = null;
        for (Act act : acts) {
            if ((untold || act.knownAt <= now) && (last == null || act.at >= last.at)) {
                last = act;
            }
        }
        return last;
    }

    /** A person stopped it or chose something else, or nothing was ever wanted. */
    void wantsNothing() {
        wanted = null;
        silenceExcuse = null;
    }
}
