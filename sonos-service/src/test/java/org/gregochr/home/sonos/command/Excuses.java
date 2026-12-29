package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.assertj.core.api.SoftAssertions;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.evening.Evening.Address;

/**
 * What a check of a random story gives no verdict on: each name, when it applies, and how many stories it may touch.
 * Nothing else is here: a change to this file counts only once the reviewer has signed it off (version 3, section 16).
 */
final class Excuses {

    // --- What happened since the room last sounded that makes a stop nobody's by design.

    static final String SPELL = "out of reach, nothing sounded since";
    static final String NEW_RUN = "a new run";
    static final String OUR_STATION_FAILED = "our station failed";
    static final String MOVED = "moved, nobody connected yet";
    static final String DROPPED = "our relay dropped the listener";

    // --- The names.

    /** The start of the name of the one silence a stale call is excused. */
    static final String STALE = "a timed-out call lands";
    static final String STALE_UNKNOWN = STALE + " that nothing could know for ours: its address used up, or a new run";
    static final String LANDS_LATE = "a timed-out call that lands more than 10 minutes after its send";
    static final String SELF_STOPPED = "a station that opens and stops by itself with a report";
    // A limit we chose, not something no service could know (section 11): its names carry the heading.
    static final String LIMIT = "a limit we chose: ";
    static final String DEAD_AFTER_PRESS =
        LIMIT + "a station dead after a press whose quick stop is used up, nothing seen moving";
    static final String DEAD_UNDER_RESTORE = LIMIT + "a station dead under a restore that was seen opening";
    static final String KILLED_DEBT = "a debt open when a run was killed";
    static final String UNDELIVERED = "a debt that a shutdown could not deliver";
    private static final String NOT_SOMEONES = "not someone's by section 3: ";
    static final String LOST_PAUSE = "unknowable: a lost pause, found after a play that never arrived";
    static final String FORGOTTEN_BY_A_KILL =
        "a silence that never reached the speaker, forgotten by a run that was killed";
    static final String LOST_ACT_GONE = "unknowable: a lost act, gone before it was seen";
    static final String NEVER_SEEN_MOVING = "unknowable: a stop never seen moving since the answer";
    static final String STILL_ON_ITS_WAY = "unknowable: the report that it played is still on its way";
    private static final String STOP_READ_AFTER = "unknowable: a stop read after ";

    // --- Silences the diary stops asking about for a reason that is not a person's act (section 15).

    static final String CHOSE_WHAT_DOES_NOT_OPEN = "asked no more: what the person chose does not open";
    static final String BACK_PAUSED = "asked no more: the speaker came back paused";
    static final String THEIRS_ENDED_SETTLING = "asked no more: back going on what is not ours, which ended";
    static final String THEIRS_ENDED_AFTER_A_SPELL = "asked no more: chosen, ended by itself after a spell";

    // --- The ceilings.

    /** The most of 4,000 stories each may touch. */
    private static final Map<String, Integer> CEILINGS = Map.ofEntries(
        // No ceiling is agreed for these four yet: any story with one is over.
        Map.entry(CHOSE_WHAT_DOES_NOT_OPEN, 0), Map.entry(BACK_PAUSED, 0),
        Map.entry(THEIRS_ENDED_SETTLING, 0), Map.entry(THEIRS_ENDED_AFTER_A_SPELL, 0),
        Map.entry(DEAD_UNDER_RESTORE, 20),
        Map.entry("a station that opens and stops by itself with a report", 13),
        Map.entry("a timed-out call lands that nothing could know for ours: its address used up, or a new run", 28),
        Map.entry("not someone's by section 3: a new run", 21),
        Map.entry("not someone's by section 3: moved, nobody connected yet", 16),
        Map.entry("not someone's by section 3: our relay dropped the listener", 9),
        Map.entry("not someone's by section 3: our station failed", 8),
        Map.entry("not someone's by section 3: out of reach, nothing sounded since", 38),
        Map.entry("unknowable: a lost act, gone before it was seen", 15),
        Map.entry("unknowable: a lost pause, found after a play that never arrived", 7),
        Map.entry("unknowable: a stop never seen moving since the answer", 12),
        Map.entry("unknowable: a stop read after our station failed", 4),
        Map.entry("unknowable: a stop read after out of reach, nothing sounded since", 7),
        Map.entry("unknowable: the report that it played is still on its way", 4));

    private Excuses() {
    }

    /** Of the main run: at most 5 in 100 stories with any excuse, no name not listed, none over its ceiling. */
    static void assertWithin(SoftAssertions all, List<String> over) {
        all.assertThat(over).as("excuses over their limits").isEmpty();
    }

    /** What of those limits is broken, each by name. */
    static List<String> over(int seeds, int touched, Map<String, Integer> byName) {
        List<String> over = new ArrayList<>();
        if (touched > seeds / 20) {
            over.add("stories with any excuse: " + touched + ", at most 5 in 100 (" + seeds / 20 + ")");
        }
        byName.forEach((name, count) -> {
            if (!CEILINGS.containsKey(name)) {
                over.add("an excuse not listed: " + name + " (" + count + ")");
            } else if (count > CEILINGS.get(name)) {
                over.add("over its ceiling: " + name + " " + count + " > " + CEILINGS.get(name));
            }
        });
        return over;
    }

    static Map<String, Integer> ceilings() {
        return CEILINGS;
    }

    // --- When each applies.

    /**
     * What happened that makes a stop nobody's by design.
     *
     * @param what one of the troubles above
     * @param lostBefore when a trouble began that excuses only a lost stop from before it, else never
     * @param spell whether it is a spell out of reach: a failure of ours too, but only on an address of ours
     */
    record Trouble(String what, long lostBefore, boolean spell) {

        /** A failure of ours: it excuses a stop from then until a restore is answered. */
        static Trouble failure(String what) {
            return new Trouble(what, Long.MAX_VALUE, false);
        }

        /** A new run: it excuses only a lost stop made before it that no read had found. */
        static Trouble cutOff(String what, long second) {
            return new Trouble(what, second, false);
        }

        /**
         * A spell out of reach: a lost stop from before it, and a stop on an address of ours or an empty one until
         * the room has sound or a restore is answered, which can't be told from the dead connection running out.
         */
        static Trouble outOfReach(String what, long second) {
            return new Trouble(what, second, true);
        }

        /** Whether it explains a stop made and told now, at an address that is or isn't someone's choice. */
        boolean explains(boolean theirs) {
            return lostBefore == Long.MAX_VALUE || spell && !theirs;
        }
    }

    static String notSomeones(String why) {
        return why == null ? null : NOT_SOMEONES + why;
    }

    /**
     * Whether what is at this address after a spell was chosen by someone (section 3): not empty, not a relay of ours,
     * and not the own address of the station asked for.
     */
    static boolean theirs(Address address, String lastAsked) {
        return address != Address.EMPTY && !EveningRoom.relay(address)
            && !(EveningRoom.direct(address) && EveningRoom.key(address).equals(lastAsked));
    }

    /** Why a stop now read is one no service could be held to, or what was said of it before. */
    static String stopRead(Trouble trouble, boolean theirs, long actAt, boolean movingSeen, String said) {
        if (trouble != null && (trouble.explains(theirs) || actAt <= trouble.lostBefore())) {
            // To a read this could as well be what the trouble does to a speaker: it can't tell.
            return STOP_READ_AFTER + trouble.what();
        }
        return movingSeen ? said : NEVER_SEEN_MOVING;
    }

    /** Whether a speaker no longer shows an act no read has found. */
    static boolean goneUnseen(Act act, long second, Address address, Doing doing) {
        return act.knownAt > second && act.excuse == null && (act.address != address || act.doing != doing);
    }

    /** Whether a run that is killed forgets a silence that never reached the speaker, which still plays. */
    static boolean forgottenByAKill(DiaryPress press, boolean moving) {
        return press != null && !press.music && !press.ran && moving;
    }

    /** Whether the one stop after the last press can be undone no more. */
    static boolean quickStopGone(DiaryPress press, long second) {
        return press != null && press.music && (press.used || second - press.at > 30);
    }

    /** Why silence is excused when a station dies under a speaker that fetches it itself, or null. */
    static String deadStation(boolean restored, boolean movingSeen, boolean quickStopGone, Doing said) {
        // Seen opening after a restore, this stop can't be told from a person's (N4).
        if (restored && !movingSeen && quickStopGone) {
            return DEAD_AFTER_PRESS;
        }
        return restored && said != Doing.STOPPED ? DEAD_UNDER_RESTORE : null;
    }

    /** Why silence is excused when a timed-out call lands, or null. */
    static String landed(long after, boolean passedBy, boolean played) {
        if (after >= Checks.OWED_FOR) {
            return LANDS_LATE;
        }
        return passedBy || played ? STALE_UNKNOWN : null;
    }

    /** Why silence is excused in a new run, where the room is not moving, or null. */
    static String newRun(boolean clean, boolean reachable, Set<EveningRoom> undelivered, EveningRoom room) {
        if (!clean) {
            return KILLED_DEBT;
        }
        return !reachable || undelivered.contains(room) ? UNDELIVERED : null;
    }
}
