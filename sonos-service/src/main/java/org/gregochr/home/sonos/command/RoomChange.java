package org.gregochr.home.sonos.command;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Owed;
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
    long spellAt;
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
    long leftMoving;
    long leftAt;
    long shouldPlaySince;
    RoomFacts.Split split;
    long dropoutStop;
    long openingAt;
    long playedAt;
    boolean onStation;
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
        spellAt = facts.spellAt();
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
        leftMoving = facts.leftMoving();
        leftAt = facts.leftAt();
        shouldPlaySince = facts.shouldPlaySince();
        onStation = facts.onStation();
        split = facts.split();
        dropoutStop = facts.dropoutStop();
        openingAt = facts.openingAt();
        playedAt = facts.playedAt();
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
            closing, resignedAt, address, awaitingWord, wordAt, spellAt,
            loads, unanswered, said, settled, pauseExplains,
            playExplains, judged, restoreUntil, loadedAt, lastKey, follows, newLead, opened(), news, leftMoving,
            leftAt, shouldPlaySince, onStation, split, dropoutStop, playedAt, openingAt);
    }

    void apply(RoomEvent what) {
        switch (what) {
            case RoomEvent.Press press -> press(press);
            case RoomEvent.PressRan ran -> ran(ran);
            case RoomEvent.Seen seen -> new RoomSight(this).seen(seen);
            case RoomEvent.SoundBegins sound -> new RoomSight(this).pay(sound.seen(), sound.heard());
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
                    // Section 21: what stopped the group is this room's to show otherwise, debt or none.
                    if (follows != null && wish.stopSeen()) {
                        wish = wish.handedDown();
                    }
                    comeToLead();
                } else {
                    new RoomSight(this).leaving();
                    leads = false;
                }
                regroupedAt = now;
            }
            default -> new RoomDebts(this).apply(what);
        }
    }

    /**
     * It leads this music, as a change of group or a hand-over to it says: what a member said was its leader's state,
     * so its next word is a state too.
     */
    void comeToLead() {
        leads = true;
        Dropout.takesOver(this);
        if (follows != null) {
            follows = null;
            newLead = true;
        }
    }

    /**
     * What a late or doubted report shows: moving since the last spell, and nothing else of when. So it counts only
     * where nothing has been seen moving since a spell, and no later than just before the newest press made since:
     * a stop that a read finds is not made newer than a press by it.
     */
    void movedSinceTheSpell() {
        if (spellAt == RoomFacts.NEVER || movedAt - spellAt > 0) {
            return;
        }
        long pressed = wish.pressedAt();
        movedAt = pressed != RoomFacts.NEVER && pressed - spellAt > 0
            ? Math.min(now, pressed - 1) : now;
    }

    /** The addresses of our calls that may still land: out, or without an answer for less than 10 minutes. */
    Set<String> openCalls() {
        return Stream.concat(loads.values().stream(), unanswered.values().stream())
            .filter(sent -> now - sent.at() < Restore.OWED_FOR).map(RoomFacts.Sent::address)
            .collect(Collectors.toSet());
    }

    /**
     * A read was not answered. After a press of ours that got no answer, with the room not seen moving since, that is
     * a spell out of reach that nobody else noticed (section 25.2).
     */
    void missedARead() {
        missed++;
        if (owed != null && (owed.cause() == Cause.LOADED || owed.cause() == Cause.PRESSED)
                && owed.delivery() == Restore.Delivery.UNSURE && movedAt - owed.madeAt() <= 0
                && unanswered.values().stream().anyMatch(sent -> !sent.restore()
                    && sent.address().equals(owed.address()))) {
            spellAt = now;
            wordAt = now;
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
        // The group's question is not the joiner's.
        split = null;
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
        spellAt = own.spellAt();
        pauseExplains = own.pauseExplains();
        playExplains = own.playExplains();
        pausedSince = own.pausedSince();
        followsSince = own.followsSince();
        dropoutStop = own.dropoutStop();
        playedAt = own.playedAt();
        missed = own.missed();
        loads.clear();
        loads.putAll(own.loads());
        unanswered.clear();
        unanswered.putAll(own.unanswered());
        regroupedAt = now;
    }

    private void press(RoomEvent.Press press) {
        wish = wish.pressed(new Wish.Press(number, now, RoomFacts.NEVER, press.music(), false, at.seq()));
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
            news = news.pausedByUs(now);
            if (pausedSince == RoomFacts.NEVER) {
                // Known to be paused from when it ran, report or no report.
                pausedSince = at.seq();
            }
        } else {
            news = news.playedByUs();
            playExplains = said != Doing.PLAYING;
            aliveAt = now;
        }
    }

}
