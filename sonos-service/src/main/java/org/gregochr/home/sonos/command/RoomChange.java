package org.gregochr.home.sonos.command;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Ended;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.gregochr.home.sonos.command.Restore.Observation;
import org.gregochr.home.sonos.command.Restore.Owed;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.gregochr.home.sonos.command.RoomFacts.Sent;

/**
 * A {@link RoomFacts} being changed by one {@link RoomEvent}: what was wanted and what the speaker shows; what is owed
 * is {@link RoomDebts}'.
 */
final class RoomChange {

    final Mark at;
    final long now;
    final long number;
    Wish wish;
    long heardAt;
    long movedAt;
    long aliveAt;
    long stoppedAt;
    long quietAt;
    Owed owed;
    RoomFacts.Kept kept;
    boolean playedThere;
    boolean playedElsewhere;
    String elsewhere;
    long pausedSince;
    int missed;
    long followsSince;
    long regroupedAt;
    boolean leads;
    int waiting;
    boolean judging;
    boolean closing;
    long resignedAt;
    String address;
    boolean awaitingWord;
    long wordAt;
    final Map<Long, Sent> loads;
    final Map<String, Sent> unanswered;
    Doing said;
    Doing settled;
    boolean pauseExplains;
    boolean playExplains;
    final Map<Cause, Long> judged = new EnumMap<>(Cause.class);
    long restoreUntil;
    long loadedAt;
    String lastKey;
    String follows;
    boolean newLead;
    long openedAt;
    News news;
    /** When what is being seen happened, for the intents: now, or the doubted report's time where a read agrees. */
    private long told;
    private final Restore.Owed was;

    RoomChange(RoomFacts facts, Mark at, long number) {
        this.at = at;
        this.now = at.at();
        this.number = number;
        wish = facts.wish();
        heardAt = facts.heardAt();
        movedAt = facts.movedAt();
        aliveAt = facts.aliveAt();
        stoppedAt = facts.stoppedAt();
        quietAt = facts.quietAt();
        owed = facts.owed();
        kept = facts.kept();
        playedThere = facts.playedThere();
        playedElsewhere = facts.playedElsewhere();
        elsewhere = facts.elsewhere();
        pausedSince = facts.pausedSince();
        missed = facts.missed();
        followsSince = facts.followsSince();
        regroupedAt = facts.regroupedAt();
        leads = facts.leads();
        waiting = facts.waiting();
        judging = facts.judging();
        closing = facts.closing();
        resignedAt = facts.resignedAt();
        address = facts.address();
        awaitingWord = facts.awaitingWord();
        wordAt = facts.wordAt();
        loads = new HashMap<>(facts.loads());
        unanswered = new HashMap<>(facts.unanswered());
        said = facts.said();
        settled = facts.settled();
        pauseExplains = facts.pauseExplains();
        playExplains = facts.playExplains();
        judged.putAll(facts.judged());
        restoreUntil = facts.restoreUntil();
        loadedAt = facts.loadedAt();
        lastKey = facts.lastKey();
        follows = facts.follows();
        newLead = facts.newLead();
        openedAt = facts.openedAt();
        news = facts.news();
        told = now;
        was = facts.owed();
    }

    /** When the debt open after this change was made or renewed: a new one, or one that counts from elsewhere. */
    private long opened() {
        if (owed == null) {
            return RoomFacts.NEVER;
        }
        return was == null || was.number() != owed.number() || was.from() != owed.from() ? now : openedAt;
    }

    RoomFacts facts() {
        return new RoomFacts(wish, heardAt, movedAt, aliveAt, stoppedAt, quietAt, owed, kept, playedThere,
            playedElsewhere, elsewhere, pausedSince, missed, followsSince, regroupedAt, leads, waiting, judging,
            closing, resignedAt, address, awaitingWord, wordAt, loads, unanswered, said, settled, pauseExplains,
            playExplains, judged, restoreUntil, loadedAt, lastKey, follows, newLead, opened(), news);
    }

    void apply(RoomEvent what) {
        switch (what) {
            case RoomEvent.Press press -> press(press);
            case RoomEvent.PressRan ran -> ran(ran);
            case RoomEvent.Seen seen -> seen(seen);
            case RoomEvent.SoundBegins sound -> pay(sound.seen(), sound.heard());
            default -> applyRest(what);
        }
    }

    /** What the service itself says of the room. */
    private void applyRest(RoomEvent what) {
        switch (what) {
            case RoomEvent.Waiting is -> waiting = Math.max(0, waiting + (is.is() ? 1 : -1));
            case RoomEvent.Judging is -> judging = is.is();
            case RoomEvent.QuietSwap _ -> swapping();
            case RoomEvent.Regrouped group -> {
                if (group.leads()) {
                    comeToLead();
                }
                leads = group.leads();
                regroupedAt = now;
            }
            default -> new RoomDebts(this).apply(what);
        }
    }

    /** A member comes to lead: what it said as a member was its leader's state, so its next word is a state too. */
    void comeToLead() {
        if (follows != null) {
            follows = null;
            newLead = true;
        }
    }

    /** Our own swap: what it brings is no landing of an earlier call, and no one's stop. */
    private void swapping() {
        unanswered.clear();
        // The swap's address isn't told, so which reports are older than it can't be told either.
        news = News.none();
        pauseExplains = true;
        playExplains = false;
    }

    /** A room that joined a group: that group's record but for what was its leader's alone. */
    void handedOn() {
        owed = null;
        kept = null;
        restoreUntil = RoomFacts.NEVER;
    }

    /**
     * The group's record is taken on; what was sent to the joiner's own speaker stays with it, and so does what it last
     * said, what it waits for, and what its speaker holds and will say next.
     */
    void joined(String leader, RoomFacts own) {
        owed = null;
        kept = null;
        leads = false;
        follows = leader;
        newLead = false;
        news = own.news();
        said = own.said();
        settled = own.settled();
        address = own.address();
        waiting = own.waiting();
        judging = own.judging();
        awaitingWord = own.awaitingWord();
        wordAt = own.wordAt();
        pauseExplains = own.pauseExplains();
        playExplains = own.playExplains();
        pausedSince = own.pausedSince();
        followsSince = own.followsSince();
        missed = own.missed();
        loads.clear();
        loads.putAll(own.loads());
        unanswered.clear();
        unanswered.putAll(own.unanswered());
        regroupedAt = now;
    }

    private void press(RoomEvent.Press press) {
        wish = wish.pressed(new Wish.Press(number, now, RoomFacts.NEVER, press.music(), false));
        if (press.music() && press.sounding()) {
            heardAt = now;
        }
    }

    private void ran(RoomEvent.PressRan ran) {
        if (ran.did() == RoomEvent.Did.NOTHING) {
            // The press is taken out of the order it was told in, by Memory.
            return;
        }
        boolean paused = ran.did() == RoomEvent.Did.PAUSED;
        wish = wish.ran(ran.press(), !paused, now);
        if (paused) {
            pauseExplains = said != Doing.PAUSED && said != Doing.STOPPED;
            playExplains = false;
        } else {
            playExplains = said != Doing.PLAYING;
            aliveAt = now;
        }
    }

    /** The first thing a speaker says after it was out of reach: what an out of reach debt counts from. */
    private boolean word() {
        if (!awaitingWord) {
            return false;
        }
        awaitingWord = false;
        wordAt = now;
        new RoomDebts(this).firstWord();
        return true;
    }

    /** What any look at the speaker shows. */
    private void looked(Observation seen) {
        if (address != null && !address.equals(seen.address())) {
            // Another address: what was given up on is no longer there.
            resignedAt = RoomFacts.NEVER;
        }
        address = seen.address();
        since(seen);
        movedFromWhereItStood(seen);
        if (seen.doing() == Doing.PLAYING) {
            // Seen playing there: it has arrived.
            unanswered.remove(seen.address());
            loads.replaceAll((load, sent) -> sent.address().equals(seen.address())
                ? sent.seenArrived() : sent);
        }
    }

    /** A room seen anywhere but stopped at a load's address: stopped there again is a change, and a landing. */
    private void movedFromWhereItStood(Observation seen) {
        loads.replaceAll((load, sent) -> stands(sent, seen) ? sent : sent.seenOtherwise());
        unanswered.replaceAll((where, sent) -> stands(sent, seen) ? sent : sent.seenOtherwise());
    }

    private static boolean stands(Sent sent, Observation seen) {
        return seen.doing() == Doing.STOPPED && sent.address().equals(seen.address());
    }

    /** Since when it follows another player, and when it was last seen quiet. */
    private void since(Observation seen) {
        if (seen.address() == null || !seen.address().startsWith("x-rincon:")) {
            followsSince = RoomFacts.NEVER;
        } else if (followsSince == RoomFacts.NEVER) {
            followsSince = now;
        }
        if (seen.doing() == Doing.STOPPED) {
            stoppedAt = now;
        }
        if (seen.doing() == Doing.STOPPED || seen.doing() == Doing.PAUSED) {
            quietAt = now;
        }
    }

    /** Whether a read was answered; one that was not says nothing. */
    private boolean answered(Observation seen) {
        if (seen.address() == null) {
            missed++;
            return false;
        }
        missed = 0;
        judging = false;
        return true;
    }

    /**
     * The speaker, reported or read: one and the same, and what a stop was is found here and nowhere else. A report
     * that may be old news is not seen at all until a read has said ({@link News}).
     */
    private void seen(RoomEvent.Seen what) {
        if (what.from() == RoomEvent.From.REPORT) {
            report(what);
        } else {
            read(what);
        }
    }

    private void report(RoomEvent.Seen what) {
        switch (news.of(what.seen(), now)) {
            case OLD -> {
                // About older music: no word about now.
            }
            case DOUBTED -> news = news.doubting(new News.Report(what.seen(), what.heard(), now, what.first()));
            case COUNTS -> {
                news = news.settled();
                look(what);
            }
        }
    }

    /**
     * A read, which is never old news. The one a doubted report asked for is begun after the call ended: where it
     * agrees, the report dates what it found; where it failed, a stop or pause reported is someone's.
     */
    private void read(RoomEvent.Seen what) {
        News.Report doubted = loads.isEmpty() ? news.doubted() : null;
        if (doubted != null) {
            news = news.settled();
        }
        if (!answered(what.seen())) {
            if (doubted != null) {
                takenAsTold(doubted);
            }
            return;
        }
        news = news.found(what.seen().address());
        if (doubted != null && doubted.seen().doing() == what.seen().doing()
                && doubted.seen().address().equals(what.seen().address())) {
            told = doubted.at();
            look(new RoomEvent.Seen(what.seen(), what.heard(), RoomEvent.From.REPORT, doubted.first()));
        } else {
            look(what);
        }
    }

    /** The read failed: a stop or pause reported stands, and a report that it played said nothing. */
    private void takenAsTold(News.Report doubted) {
        Doing doing = doubted.seen().doing();
        if (doing == Doing.STOPPED || doing == Doing.PAUSED) {
            told = doubted.at();
            look(new RoomEvent.Seen(doubted.seen(), doubted.heard(), RoomEvent.From.REPORT, doubted.first()));
        }
    }

    private void look(RoomEvent.Seen what) {
        Observation seen = what.seen();
        // The first word of a new subscription, or of a member come to lead, is a state and no change.
        final boolean first = what.first() || newLead;
        newLead = false;
        final boolean spellWord = word();
        final Doing was = said;
        final Doing wasSettled = settled;
        said = seen.doing();
        if (seen.doing() != Doing.TRANSITIONING) {
            settled = seen.doing();
        }
        paused(seen.doing(), now);
        looked(seen);
        movingElsewhere(seen, what.heard());
        moving(seen, what.heard());
        heardAtStart(what);
        if (new RoomDebts(this).landed(seen)) {
            return;
        }
        switch (seen.doing()) {
            case PLAYING -> playingSeen(what, first, wasSettled, spellWord);
            case PAUSED -> pausedSeen(first, was);
            case STOPPED -> stoppedSeen(what, first, was, spellWord);
            case TRANSITIONING -> {
                // Opening says nothing of anyone's doing.
            }
        }
    }

    /** A new run that hears the room playing, or about to, at its start: it is alive. */
    private void heardAtStart(RoomEvent.Seen what) {
        if (what.first() && (what.seen().doing() == Doing.PLAYING || what.seen().doing() == Doing.TRANSITIONING)) {
            aliveAt = now;
        }
    }

    private void pausedSeen(boolean first, Doing was) {
        if (pauseExplains) {
            pauseExplains = false;
            return;
        }
        playExplains = false;
        wish = wish.silenceReached();
        if (was != Doing.PAUSED && !first) {
            wish = wish.did(Wish.Kind.PAUSE, told);
        }
    }

    /**
     * A stop is ours (our pause, our load not yet answered, or one the debt's cause excuses until a restore of it has
     * been answered), or it is no change, or it is a person's.
     */
    private void stoppedSeen(RoomEvent.Seen what, boolean first, Doing was, boolean spellWord) {
        if (pauseExplains) {
            pauseExplains = false;
            return;
        }
        if (!loads.isEmpty() || exempt(what.seen(), what.heard())) {
            return;
        }
        playExplains = false;
        wish = wish.silenceReached();
        boolean stopping = (was == Doing.PLAYING || was == Doing.TRANSITIONING) && !spellWord && !first;
        // A read can't say when: music pressed since it was last heard makes an old stop older than the press.
        boolean older = what.from() == RoomEvent.From.READ && owed != null && facts().otherPressSinceMoving(owed);
        if (stopping && !older) {
            wish = wish.did(Wish.Kind.STOP, told);
        }
    }

    /** Whether PLAYING from what it did before is a person's start: see 3.5 and version 3. */
    private boolean aStart(Doing wasSettled, boolean first) {
        boolean fromQuiet = wasSettled == Doing.STOPPED || wasSettled == Doing.PAUSED;
        boolean oursIsOpen = waiting > 0 || playExplains;
        return wish.last() == Last.SILENCE && fromQuiet && !oursIsOpen && (wish.actGoverns() || afterAPress(first));
    }

    /** After a silence pressed here: not the first word, and after one that ran, only once seen quiet since. */
    private boolean afterAPress(boolean first) {
        Wish.Press press = wish.press();
        return !first && (press.ranAt() == RoomFacts.NEVER || quietAt - press.ranAt() >= 0);
    }

    private void playingSeen(RoomEvent.Seen what, boolean first, Doing wasSettled, boolean spellWord) {
        playing(what.seen());
        pay(what.seen(), what.heard());
        if (!first && aStart(wasSettled, spellWord)) {
            wish = wish.did(Wish.Kind.START, told);
            aliveAt = now;
        }
        playExplains = false;
        pauseExplains = false;
    }

    /** Seen going, or our audio reaching it: what a stop found by a later read is compared with. */
    private void moving(Observation seen, Evidence evidence) {
        if (seen.doing() == Doing.PLAYING || seen.doing() == Doing.TRANSITIONING || evidence.connectedSent()) {
            movedAt = now;
        }
    }

    /** Sound of the music: it pays a debt, and is what was last heard. */
    private void pay(Observation seen, Evidence evidence) {
        boolean sounds;
        if (owed == null) {
            sounds = RoomFacts.heard(seen, evidence);
        } else {
            // A room that no longer leads this music is not where it would sound, and the relay's dies with shutdown.
            // Nor is what the load was to replace, still playing: its load has not been seen (section 1).
            sounds = leads && !(closing && seen.relayed()) && !Restore.wasThere(seen, owed)
                && Restore.sound(owed, seen, evidence, now);
            if (sounds) {
                owed = null;
                restoreUntil = RoomFacts.NEVER;
            }
        }
        if (sounds) {
            heardAt = now;
        }
    }

    private void playing(Observation seen) {
        if (owed != null) {
            playedThere |= seen.address().equals(owed.replaced());
            playedElsewhere |= notOurs(seen);
        }
    }

    /** Neither of the debt's addresses, nor empty. */
    private static boolean notOurs(Observation seen) {
        return seen.address() != null && !seen.relayed() && !seen.direct() && !seen.address().isEmpty();
    }

    /**
     * Notes the address of a speaker seen going somewhere that is not ours: what follows there is a person's. Ours
     * are any relay address of ours that no audio goes to, as a dead connection may be running out, and the debt's
     * own station's own address; another station's own address needs no relay, so it was chosen.
     */
    private void movingElsewhere(Observation seen, Evidence evidence) {
        boolean moving = seen.doing() == Doing.PLAYING || seen.doing() == Doing.TRANSITIONING;
        if (!moving || owed == null || seen.address() == null || seen.address().isEmpty() || seen.direct()) {
            return;
        }
        if (!seen.anyRelay() || Restore.counted(owed, evidence).connectedSent()) {
            elsewhere = seen.address();
        }
    }

    private void paused(Doing doing, long since) {
        if (doing != Doing.PAUSED) {
            pausedSince = RoomFacts.NEVER;
        } else if (pausedSince == RoomFacts.NEVER) {
            pausedSince = since;
        }
    }

    /** The stops that are nobody's doing: the row decides at the next read. */
    private boolean exempt(Observation seen, Evidence evidence) {
        if (owed == null || owed.restored()) {
            return false;
        }
        Evidence counted = Restore.counted(owed, evidence);
        return switch (owed.cause()) {
            case STATION_FAILED, LEFT_OVER -> true;
            // Back and seen going elsewhere, what follows there is a person's; on ours it can't be told (W8).
            case OUT_OF_REACH -> !seen.address().equals(elsewhere);
            case LISTENER_LOST -> counted.ending() != Ended.BY_SPEAKER;
            case LOADED -> owed.by() == RoomEvent.By.MOVE && seen.relayed() && !counted.joined();
            case PRESSED, HANDED_BACK -> false;
        };
    }
}
