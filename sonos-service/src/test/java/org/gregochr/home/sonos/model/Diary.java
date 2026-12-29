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
    static final String UNDELIVERED = "debt-a-shutdown-could-not-deliver";
    static final String AFTER_THE_RUN = "call-of-a-run-that-landed-after-it-ended";
    static final String LANDED_LATE = "call-that-landed-over-10-min-after-its-send";
    static final String SILENCE_FORGOTTEN = "silence-that-never-reached-forgotten-by-a-killed-run";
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

    private static final long NEVER = DiaryPage.NEVER;
    private static final long TEN_MINUTES = Duration.ofMinutes(10).toNanos();
    private static final long QUICK = Duration.ofSeconds(30).toNanos();
    private static final long LEAVES_WITHIN = Duration.ofSeconds(10).toNanos();
    private static final long STRETCH = Duration.ofSeconds(210).toNanos();
    private static final long UNTRIED_STRETCH = Duration.ofSeconds(60).toNanos();
    private static final int RESTORES = 5;

    private final Map<Integer, DiaryPage> pages = new HashMap<>();
    private final List<Verdict> verdicts = new ArrayList<>();
    private long presses;

    private DiaryPage page(int room) {
        return pages.computeIfAbsent(room, key -> new DiaryPage());
    }

    List<Verdict> verdicts() {
        return verdicts;
    }

    /** A press, whether or not it is accepted; the number names it when it runs. */
    long pressed(List<Integer> group, boolean music, long at) {
        long id = ++presses;
        for (int room : group) {
            DiaryPage page = page(room);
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
            DiaryPage page = page(room);
            if (page.press == id) {
                page.ranAt = now;
                page.pressMusic = music;
            }
            page.moveUnheard &= !music;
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
            DiaryPage page = page(room);
            page.askedAt = now;
            page.failedUnanswered = false;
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
            DiaryPage page = page(room);
            if (page.silenceLast()) {
                page.quietedAt = now;
            }
        }
    }

    /** A person stopped, paused or started the speaker, noted when it happens, its report lost or not. */
    void acted(List<Integer> group, boolean music, boolean stop, boolean lost, boolean away, long now) {
        for (int room : group) {
            DiaryPage page = page(room);
            page.actWas = page.actAt;
            page.actWasMusic = page.actMusic;
            page.actAt = now;
            page.actMusic = music;
            page.actStop = stop;
            page.actLost = lost;
            page.actAway = away;
            page.actTroubled = page.failedUnanswered;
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
        recovered(group);
    }

    /** The rooms play again where the service can see it, or are asked for again: no failure is pending. */
    void recovered(List<Integer> group) {
        group.forEach(room -> page(room).failedUnanswered = false);
    }

    private static void good(DiaryPage page, long now) {
        page.goodAt = now;
        page.restores = 0;
        page.reached = 0;
    }

    /** Whether a press for music in the last 10 min has not been heard. */
    boolean unheardPress(int room, long now) {
        DiaryPage page = page(room);
        return page.pressMusic && now - page.pressedAt <= TEN_MINUTES && page.heardAt - page.pressCounts() < 0;
    }

    /** When the room's last press was. */
    long pressedAt(int room) {
        return page(room).pressedAt;
    }

    /**
     * Our station sounds. {@code unseen}: nobody can know of this sound, out of reach and on no relay of ours;
     * {@code loaded}: it is on the address last loaded, over a connection made since the press.
     */
    void sounded(List<Integer> group, boolean unseen, boolean loaded, long now) {
        for (int room : group) {
            DiaryPage page = page(room);
            page.soundUnseen = unseen;
            page.soundedAt = now;
            if (loaded) {
                page.heardAt = now;
            }
            good(page, now);
        }
    }

    /** A shutdown that could not hand the rooms what they were owed. */
    void undelivered(List<Integer> group, long now) {
        group.forEach(room -> page(room).undeliveredAt = now);
    }

    /** A call of a run that had ended landed and stopped the rooms. */
    void landedAfterTheRun(List<Integer> group, long now) {
        group.forEach(room -> page(room).afterTheRunAt = now);
    }

    /** A call landed more than 10 min after its send and stopped the rooms. */
    void landedLate(List<Integer> group, long now) {
        group.forEach(room -> page(room).landedLateAt = now);
    }

    /** The stop is as if it never was. */
    private static void undo(DiaryPage page) {
        page.actAt = page.actWas;
        page.actMusic = page.actWasMusic;
        page.quietedAt = page.quietedWas;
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

    /**
     * A failure of ours. Until the first restore for it is answered, or the room sounds or is asked for again, a
     * person's stop cannot be told from the one the failure was about to bring.
     */
    void failed(List<Integer> group) {
        group.forEach(room -> page(room).failedUnanswered = true);
    }

    /** The station fails, the listener is lost, the speaker goes out of reach or a new run begins. */
    void trouble(List<Integer> group, long now) {
        for (int room : group) {
            page(room).troubleAt = now;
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

    /** A run is killed: a pause pressed that never reached the speaker is nowhere but in its memory. */
    void killed(List<Integer> group) {
        for (int room : group) {
            DiaryPage page = page(room);
            if (page.silenceLast() && !page.silencedByAct() && page.ranAt - page.pressedAt < 0) {
                page.unsaidSilence = page.press;
            }
        }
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
        DiaryPage gone = page(leader);
        for (int room : others) {
            DiaryPage page = gone.copy();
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
        DiaryPage page = page(room);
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
        // Check 2: "the stop it undoes is no silence any more, so that restore's own later tries are allowed too".
        if (quick && arrives) {
            undo(page);
        }
        page.failedUnanswered &= !taken;
        // A newer load than a move's: what stops now is not a move nobody had connected to.
        page.moveUnheard &= !taken;
        if (arrives) {
            count(page, room, now, taken, handBack);
        }
    }

    /** Check 3: at most 5 restores since the last thing that asked for music, one more at shutdown. */
    private void count(DiaryPage page, int room, long now, boolean taken, boolean handBack) {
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
    private static boolean quickStop(DiaryPage page) {
        // The 30 s count from when the press's play was sent, as section 1 counts a press from when it ran.
        return page.silencedByAct() && page.actStop && !page.actReplaced && page.pressMusic
            && page.actAt - page.pressCounts() <= QUICK && page.heardAt - page.pressCounts() < 0
            && page.quickUsed != page.press;
    }

    private static String excuseForQuiet(DiaryPage page) {
        if (!page.silencedByAct()) {
            return page.unsaidSilence == page.press ? SILENCE_FORGOTTEN : null;
        }
        return excuseForAct(page);
    }

    private static String excuseForAct(DiaryPage page) {
        if (page.actAway) {
            return OUT_OF_REACH_ACT;
        }
        // Section 11: stopped by a person "between a failure of ours and the first answered restore for it, the speaker
        // not yet STOPPED by the failure itself"; a pause there is still a pause.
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
        DiaryPage page = page(room);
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
    private static boolean wanted(DiaryPage page, long now, boolean elsewhere) {
        long since = page.askedOrSounded();
        return since > NEVER && now - since <= TEN_MINUTES && !page.silenceLast() && page.quietedAt - since < 0
            && !page.choseElse && !elsewhere;
    }

    private void forgotten(DiaryPage page, int room, long now, String what) {
        verdicts.add(new Verdict(Check.FORGOTTEN, room, now, what + " (asked " + Duration.ofNanos(now - page.askedAt)
            .toSeconds() + " s ago, sounded " + Duration.ofNanos(now - page.soundedAt).toSeconds() + " s ago)",
            excuseForSilence(page)));
    }

    /** A debt or a call that ended with its run, or came too late to be anything but silence. */
    private static String excuseForWhatWasLost(DiaryPage page) {
        long since = page.askedOrSounded();
        if (page.undeliveredAt - since >= 0) {
            return UNDELIVERED;
        }
        if (page.afterTheRunAt - since >= 0) {
            return AFTER_THE_RUN;
        }
        return page.landedLateAt - since >= 0 ? LANDED_LATE : null;
    }

    private static String excuseForSilence(DiaryPage page) {
        if (page.gaveUpAt - page.askedOrSounded() >= 0) {
            return STOPPED_BY_ITSELF;
        }
        if (page.staleLandedAt - page.askedOrSounded() >= 0) {
            return LATE_LANDING;
        }
        String lost = excuseForWhatWasLost(page);
        if (lost != null) {
            return lost;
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
