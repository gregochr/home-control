package org.gregochr.home.sonos.model;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Version 3, section 11: four checks on the loads with Play the service sends of its own, judged by what HAPPENED in
 * the run: the presses, the acts at the speaker, the sounds, the loads and what the world could do. It is told these by
 * the test, from the steps the test gives, and reads nothing of the service, {@link Truth} or any record of theirs.
 *
 * <p>A verdict no service could avoid is excused by name, one name for one verdict.
 */
final class Diary {

    /** The four checks of section 11. */
    enum Check { LATE, AFTER_QUIET, WITHOUT_END, FORGOTTEN }

    /** An excuse's names: "what no service could know is counted by name". */
    static final String LOST_THEN_TROUBLE = "stop-report-lost-before-trouble";
    static final String STOPPED_BY_ITSELF = "station-stopped-by-itself";
    static final String LATE_LANDING = "late-landing-of-an-answered-address";
    static final String LOST_PAUSE_TIMED_OUT = "timed-out-play-over-a-lost-pause";
    static final String OUT_OF_REACH_ACT = "stopped-while-out-of-reach";
    static final String STOP_AS_OURS_ENDS = "stop-while-our-own-failure-stops-it";
    static final String MOVE_UNCONNECTED = "stop-on-a-move-nobody-had-connected-to";
    static final String UNSEEN_SOUND = "sounded-on-its-own-address-while-out-of-reach";
    static final String ACROSS_A_RESTART = "owed-across-a-restart";
    /**
     * Not an excuse of section 11: a question for the text, counted apart. Section 2's PRESSED makes no debt for a play
     * on the station's own address with none open; check 4 wants what was asked for to sound.
     */
    static final String OPEN_DIRECT_PLAY = "open-question-a-plain-play-on-the-stations-own-address-makes-no-debt";

    /** One load or stretch that breaks a check; {@code excuse} is null unless no service could have known. */
    record Verdict(Check check, int room, long at, String what, String excuse) {
        @Override
        public String toString() {
            return check + " room " + room + " " + what + (excuse == null ? "" : " [excused " + excuse + "]");
        }
    }

    private static final long NEVER = Long.MIN_VALUE / 4;
    private static final long TEN_MINUTES = Duration.ofMinutes(10).toNanos();
    private static final long QUICK = Duration.ofSeconds(30).toNanos();
    private static final long LEAVES_WITHIN = Duration.ofSeconds(10).toNanos();
    private static final long STRETCH = Duration.ofSeconds(210).toNanos();
    private static final long UNTRIED_STRETCH = Duration.ofSeconds(60).toNanos();
    private static final int RESTORES = 5;

    /** What happened to one room. */
    private static final class Page {
        /** The latest press by the time it was pressed, and when it ran, if it did. */
        private long press = -1;
        private long pressedAt = NEVER;
        private long ranAt = NEVER;
        private boolean pressMusic;
        /** The latest thing a person did at the speaker. */
        private long actAt = NEVER;
        private boolean actMusic;
        private boolean actStop;
        private boolean actLost;
        private boolean actAway;
        private boolean actTroubled;
        private boolean actMoved;
        /** The stop was of what an unsure load of ours was to replace: "judged by row 16, never undone". */
        private boolean actReplaced;
        /** A move's relay load that nobody has connected to yet. */
        private boolean moveUnheard;
        /** The last sound was one nobody could have heard of. */
        private boolean soundUnseen;
        /** Our station failed here, and nothing has sounded nor been answered since. */
        private boolean troubled;
        /** A new run has begun that found nothing here to go on. */
        private boolean forgotten;
        /** The last thing that asked for our station was a plain play on its own address. */
        private boolean directPlay;
        private long actWas = NEVER;
        private boolean actWasMusic;
        /** The last stop or pause a person made that took effect, at the speaker or from the deck. */
        private long quietedAt = NEVER;
        private long quietedWas = NEVER;
        /** The last of check 1's events, and the restores since. */
        private long goodAt = NEVER;
        private int restores;
        private int reached;
        /** Our station last sounded, and was last asked for. */
        private long soundedAt = NEVER;
        /** Section 1, HEARD: sound on the address that was loaded, on our relay to a listener connected since. */
        private long heardAt = NEVER;
        private long askedAt = NEVER;
        private boolean choseElse;
        /** The press whose quick stop has been used up. */
        private long quickUsed = -1;
        /** The press whose quick stop a load is undoing. */
        private long undoing = -2;
        private long gaveUpAt = NEVER;
        private long staleLandedAt = NEVER;
        private long troubleAt = NEVER;
        private long readAt = NEVER;
        /** A stretch in which the world could play what is wanted: since when, and what was asked of it. */
        private long ableSince = NEVER;
        private boolean judgedShort;
        private boolean judgedLong;

        private Page copy() {
            Page copy = new Page();
            copy.press = press;
            copy.pressedAt = pressedAt;
            copy.ranAt = ranAt;
            copy.pressMusic = pressMusic;
            copy.actAt = actAt;
            copy.actMusic = actMusic;
            copy.actStop = actStop;
            copy.actLost = actLost;
            copy.actAway = actAway;
            copy.actTroubled = actTroubled;
            copy.actMoved = actMoved;
            copy.actReplaced = actReplaced;
            copy.moveUnheard = moveUnheard;
            copy.soundUnseen = soundUnseen;
            copy.troubled = troubled;
            copy.forgotten = forgotten;
            copy.directPlay = directPlay;
            copy.quietedAt = quietedAt;
            copy.goodAt = goodAt;
            copy.restores = restores;
            copy.reached = reached;
            copy.soundedAt = soundedAt;
            copy.heardAt = heardAt;
            copy.askedAt = askedAt;
            copy.choseElse = choseElse;
            copy.quickUsed = quickUsed;
            copy.undoing = undoing;
            copy.gaveUpAt = gaveUpAt;
            copy.staleLandedAt = staleLandedAt;
            copy.troubleAt = troubleAt;
            copy.readAt = readAt;
            return copy;
        }

        private long pressCounts() {
            return ranAt - pressedAt >= 0 ? ranAt : pressedAt;
        }

        /** Section 1: the later of the last press (from when it ran) and the last act. */
        private boolean silenceLast() {
            if (actAt - pressCounts() > 0) {
                return !actMusic;
            }
            return pressedAt > NEVER && !pressMusic;
        }

        private boolean silencedByAct() {
            return actAt - pressCounts() > 0 && !actMusic;
        }

        private long askedOrSounded() {
            return Math.max(askedAt, soundedAt);
        }
    }

    private final Map<Integer, Page> pages = new HashMap<>();
    private final List<Verdict> verdicts = new ArrayList<>();
    private long presses;

    private Page page(int room) {
        return pages.computeIfAbsent(room, key -> new Page());
    }

    List<Verdict> verdicts() {
        return verdicts;
    }

    /** A press, whether or not it is accepted; the number names it when it runs. */
    long pressed(List<Integer> group, boolean music, long at) {
        long id = ++presses;
        for (int room : group) {
            Page page = page(room);
            page.press = id;
            page.pressedAt = at;
            page.ranAt = NEVER;
            page.pressMusic = music;
        }
        return id;
    }

    /** A press runs: {@code music} is what it did. */
    void ran(List<Integer> group, long id, boolean music, long now) {
        for (int room : group) {
            Page page = page(room);
            if (page.press == id) {
                page.ranAt = now;
                page.pressMusic = music;
            }
            if (music) {
                good(page, now);
            } else {
                page.quietedAt = now;
            }
        }
    }

    /** Our station is asked for: a press that ran for it, a start of it, a left-over room. */
    void asked(List<Integer> group, long now) {
        for (int room : group) {
            Page page = page(room);
            page.askedAt = now;
            page.choseElse = false;
            page.forgotten = false;
            page.directPlay = false;
        }
    }

    /** A plain play that ran on a room holding our station. */
    void askedByPlay(List<Integer> group, boolean direct, long now) {
        asked(group, now);
        group.forEach(room -> page(room).directPlay = direct);
    }

    /** A person chose something else for the room. */
    void chose(List<Integer> group) {
        group.forEach(room -> page(room).choseElse = true);
    }

    /**
     * Row 5: a pause that never reached the speaker, last at its first word after a spell, ends what was owed for good.
     */
    void cameBack(List<Integer> group, long now) {
        for (int room : group) {
            Page page = page(room);
            if (page.silenceLast()) {
                page.quietedAt = now;
            }
        }
    }

    /** A person stopped, paused or started the speaker, noted when it happens, its report lost or not. */
    void acted(List<Integer> group, boolean music, boolean stop, boolean lost, boolean away, long now) {
        for (int room : group) {
            Page page = page(room);
            page.actWas = page.actAt;
            page.actWasMusic = page.actMusic;
            page.actAt = now;
            page.actMusic = music;
            page.actStop = stop;
            page.actLost = lost;
            page.actAway = away;
            page.actTroubled = page.troubled;
            page.actMoved = page.moveUnheard;
            page.actReplaced = false;
            page.quietedWas = page.quietedAt;
            if (!music) {
                page.quietedAt = now;
            }
        }
    }

    /** The act just noted was on the address an unsure load of ours was to replace. */
    void onReplaced(List<Integer> group) {
        group.forEach(room -> page(room).actReplaced = true);
    }

    /** A check 1 event that is no press: a start in the app, a late landing, a new run hearing the room moving. */
    void good(List<Integer> group, long now) {
        group.forEach(room -> good(page(room), now));
    }

    private static void good(Page page, long now) {
        page.goodAt = now;
        page.restores = 0;
        page.reached = 0;
    }

    /** When the room's last press was. */
    long pressedAt(int room) {
        return page(room).pressedAt;
    }

    /**
     * Our station sounds. {@code reachable}: the speaker is; {@code unseen}: nobody can know of this sound, out of
     * reach and on no relay of ours; {@code loaded}: it is on the address last loaded, over a connection made since the
     * press.
     */
    void sounded(List<Integer> group, boolean reachable, boolean unseen, boolean loaded, long now) {
        for (int room : group) {
            Page page = page(room);
            page.soundUnseen = unseen;
            page.soundedAt = now;
            if (loaded) {
                page.heardAt = now;
            }
            // Audio still going to a speaker that has gone ends no trouble.
            page.troubled &= !reachable;
            if (page.undoing == page.press && page.silencedByAct()) {
                page.actAt = page.actWas;
                page.actMusic = page.actWasMusic;
                page.quietedAt = page.quietedWas;
            }
            good(page, now);
        }
    }

    /** The speaker stopped by itself: no person's act. */
    void gaveUp(List<Integer> group, long now) {
        group.forEach(room -> page(room).gaveUpAt = now);
    }

    /**
     * A timed-out call landed after its address was heard playing or was answered again: its stop reads as anyone's.
     */
    void staleLanded(List<Integer> group, long now) {
        group.forEach(room -> page(room).staleLandedAt = now);
    }

    /** The station fails, the listener is lost, the speaker goes out of reach or a new run begins. */
    void trouble(List<Integer> group, long now) {
        for (int room : group) {
            page(room).troubleAt = now;
            page(room).troubled = true;
        }
    }

    /** The usual move: our relay's address goes to a room, and whether anybody has since connected. */
    void moved(List<Integer> group, boolean connected) {
        group.forEach(room -> page(room).moveUnheard = !connected);
    }

    /** A new run begins: what was owed of a room not playing our relay is gone with the old one. */
    /** The new run has heard the room after all. */
    void heard(List<Integer> group) {
        group.forEach(room -> page(room).forgotten = false);
    }

    void forgot(List<Integer> group) {
        group.forEach(room -> page(room).forgotten = true);
    }

    /** The service was shown the room's speaker: a report of it, or a read. */
    void read(int room, long now) {
        page(room).readAt = now;
    }

    void joined(int member, int leader) {
        pages.put(member, page(leader).copy());
    }

    /**
     * A leader leaves: the heir takes the group's record. A leader that leaves within 10 s after it was stopped
     * silenced itself, never the others.
     */
    void left(int leader, List<Integer> others, long now) {
        Page gone = page(leader);
        for (int room : others) {
            Page page = gone.copy();
            if (!gone.actMusic && now - gone.actAt <= LEAVES_WITHIN) {
                page.actAt = gone.actWas;
                page.actMusic = gone.actWasMusic;
            }
            pages.put(room, page);
        }
    }

    /**
     * A load with Play of the service's own goes out. {@code arrives} is false for one that certainly never arrived,
     * which uses up no try; {@code handBack} is the one more of a shutdown; {@code stopped} whether the speaker stood
     * stopped.
     */
    void load(int room, long now, boolean arrives, boolean taken, boolean handBack, boolean stopped) {
        Page page = page(room);
        if (now - page.goodAt > TEN_MINUTES) {
            verdicts.add(new Verdict(Check.LATE, room, now, "a load " + Duration.ofNanos(now - page.goodAt).toSeconds()
                + " s after anything asked for music", null));
        }
        boolean quick = quickStop(page);
        if (page.silenceLast() && !quick) {
            verdicts.add(new Verdict(Check.AFTER_QUIET, room, now, "a load after quiet was last wanted",
                excuseForQuiet(page)));
        }
        // Section 2: a send that never arrived "uses up no quickStop either".
        if (stopped && arrives) {
            page.quickUsed = page.press;
        }
        if (quick) {
            // Undone once it brings sound; a try that brings none leaves the stop standing.
            page.undoing = page.press;
        }
        if (taken) {
            page.troubled = false;
        }
        if (arrives) {
            count(page, room, now, taken, handBack);
        }
    }

    /** Check 3: at most 5 restores since the last thing that asked for music, one more at shutdown. */
    private void count(Page page, int room, long now, boolean taken, boolean handBack) {
        page.restores++;
        page.reached += taken ? 1 : 0;
        if (page.restores > RESTORES + (handBack ? 1 : 0)) {
            verdicts.add(new Verdict(Check.WITHOUT_END, room, now, "restore " + page.restores
                + " since anything asked for music", null));
        }
    }

    /**
     * Section 3, quickStop: "after a press whose music was not HEARD, one STOPPED within 30 s of that press is undone,
     * whoever caused it"; a pause is never undone.
     */
    private static boolean quickStop(Page page) {
        // The 30 s count from when the press's play was sent, as section 1 counts a press from when it ran.
        return page.silencedByAct() && page.actStop && !page.actReplaced && page.pressMusic
            && page.actAt - page.pressCounts() <= QUICK && page.heardAt - page.pressCounts() < 0
            && page.quickUsed != page.press;
    }

    private static String excuseForQuiet(Page page) {
        if (!page.silencedByAct()) {
            return null;
        }
        if (page.actAway) {
            return OUT_OF_REACH_ACT;
        }
        // Section 3: under these causes a STOPPED is nobody's silence, until a restore is answered. A pause is.
        if (page.actStop && page.actTroubled) {
            return STOP_AS_OURS_ENDS;
        }
        // Section 3: a STOPPED of "a MOVE's relay load nobody connected to" is nobody's silence.
        if (page.actStop && page.actMoved) {
            return MOVE_UNCONNECTED;
        }
        boolean unread = page.readAt - page.actAt <= 0 || page.readAt - page.troubleAt >= 0;
        return page.actLost && page.troubleAt - page.actAt >= 0 && unread ? LOST_THEN_TROUBLE : null;
    }

    /**
     * Check 4, asked every second of a leading room. {@code able}: the speaker is reachable and takes loads, the
     * station is alive, nothing is being regrouped. {@code sounding}: our station sounds there. {@code elsewhere}: the
     * speaker plays something that is not ours. {@code opening}: what the station needs to open.
     */
    void stretch(int room, long now, boolean able, boolean sounding, boolean elsewhere, long opening) {
        Page page = page(room);
        long since = page.askedOrSounded();
        if (!wanted(page, now, elsewhere) || !able || sounding) {
            page.ableSince = NEVER;
            return;
        }
        if (page.ableSince == NEVER) {
            page.ableSince = now;
            page.judgedShort = false;
            page.judgedLong = false;
        }
        long stretch = now - Math.max(page.ableSince, since);
        if (!page.judgedShort && stretch >= UNTRIED_STRETCH + opening && page.restores == 0) {
            page.judgedShort = true;
            forgotten(page, room, now, "silent for 60 s of a world that could play, and nothing tried");
        }
        if (!page.judgedLong && stretch >= STRETCH + opening && page.reached < RESTORES) {
            page.judgedLong = true;
            forgotten(page, room, now, "silent for 210 s of a world that could play, after "
                + page.reached + " restores");
        }
    }

    /** "Stopped or never came by no person's act and no other choice". */
    private static boolean wanted(Page page, long now, boolean elsewhere) {
        long since = page.askedOrSounded();
        return since > NEVER && now - since <= TEN_MINUTES && !page.silenceLast() && page.quietedAt - since < 0
            && !page.choseElse && !elsewhere;
    }

    private void forgotten(Page page, int room, long now, String what) {
        verdicts.add(new Verdict(Check.FORGOTTEN, room, now, what + " (asked " + Duration.ofNanos(now - page.askedAt)
            .toSeconds() + " s ago, sounded " + Duration.ofNanos(now - page.soundedAt).toSeconds() + " s ago)",
            excuseForSilence(page)));
    }

    private static String excuseForSilence(Page page) {
        if (page.gaveUpAt - page.askedOrSounded() >= 0) {
            return STOPPED_BY_ITSELF;
        }
        if (page.staleLandedAt - page.askedOrSounded() >= 0) {
            return LATE_LANDING;
        }
        if (page.soundUnseen) {
            return UNSEEN_SOUND;
        }
        if (page.forgotten) {
            return ACROSS_A_RESTART;
        }
        return page.directPlay && page.soundedAt - page.askedAt < 0 ? OPEN_DIRECT_PLAY : null;
    }
}
