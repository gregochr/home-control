package org.gregochr.home.sonos.command;

import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Ended;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.gregochr.home.sonos.command.Restore.Observation;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.gregochr.home.sonos.command.RoomFacts.Sent;

/** What a {@link RoomChange} makes of its speaker being seen, reported or read, and of the sound it makes. */
final class RoomSight {

    private final RoomChange room;
    /** When what is being seen happened, for the intents: now, or the doubted report's time where a read agrees. */
    private long told;

    RoomSight(RoomChange room) {
        this.room = room;
        this.told = room.now;
    }

    /** The first thing a speaker says after it was out of reach: what an out of reach debt counts from. */
    private boolean word() {
        if (!room.awaitingWord) {
            return false;
        }
        room.awaitingWord = false;
        room.wordAt = room.now;
        new RoomDebts(room).firstWord();
        return true;
    }

    /** What any look at the speaker shows. */
    private void looked(Observation seen) {
        if (room.address != null && !room.address.equals(seen.address())) {
            // Another address: what was given up on is no longer there.
            room.resignedAt = RoomFacts.NEVER;
        }
        room.address = seen.address();
        room.onStation = seen.direct() || seen.relayed();
        since(seen);
        movedFromWhereItStood(seen);
        if (seen.doing() == Doing.PLAYING) {
            // Seen playing there: it has arrived.
            room.unanswered.remove(seen.address());
            room.loads.replaceAll((load, sent) -> sent.address().equals(seen.address())
                ? sent.seenArrived() : sent);
        }
    }

    /** A room seen anywhere but stopped at a load's address: stopped there again is a change, and a landing. */
    private void movedFromWhereItStood(Observation seen) {
        room.loads.replaceAll((load, sent) -> stands(sent, seen) ? sent : sent.seenOtherwise());
        room.unanswered.replaceAll((where, sent) -> stands(sent, seen) ? sent : sent.seenOtherwise());
    }

    private static boolean stands(Sent sent, Observation seen) {
        return seen.doing() == Doing.STOPPED && sent.address().equals(seen.address());
    }

    /** Since when it follows another player, and when it was last seen quiet. */
    private void since(Observation seen) {
        if (seen.address() == null || !seen.address().startsWith("x-rincon:")) {
            room.followsSince = RoomFacts.NEVER;
        } else if (room.followsSince == RoomFacts.NEVER) {
            room.followsSince = room.now;
        }
        if (seen.doing() == Doing.STOPPED) {
            room.stoppedAt = room.now;
        }
        if (seen.doing() == Doing.STOPPED || seen.doing() == Doing.PAUSED) {
            room.quietAt = room.now;
        }
    }

    /** Whether a read was answered; one that was not says nothing. */
    private boolean answered(Observation seen) {
        if (seen.address() == null) {
            room.missed++;
            return false;
        }
        room.missed = 0;
        room.judging = false;
        return true;
    }

    /**
     * The speaker, reported or read: one and the same, and what a stop was is found here and nowhere else. A report
     * that may be old news is not seen at all until a read has said ({@link News}).
     */
    void seen(RoomEvent.Seen what) {
        if (what.from() == RoomEvent.From.REPORT) {
            report(what);
        } else {
            read(what);
        }
    }

    private void report(RoomEvent.Seen what) {
        Evidence heard = room.owed == null ? what.heard() : Restore.counted(room.owed, what.heard());
        boolean sounds = what.seen().relayed() && heard.joinedSent();
        if (room.wish.stopHanded() && playsOurs(what.seen())) {
            // It may have been sent before the stop that was handed down: a read is to say.
            doubted(what);
            return;
        }
        switch (room.news.of(what.seen(), sounds, what.subscribed(), room.now)) {
            case OLD -> older(what);
            case DOUBTED -> doubted(what);
            case COUNTS -> {
                room.news = room.news.settled();
                look(what);
            }
        }
    }

    /**
     * About the music our load replaced, or music before that: it says nothing of the load. It pays nothing, ends no
     * debt and writes no intent, but it is still the speaker's: after a spell its first word, and movement. And a pause
     * there is a person's, late or not, as no load of ours brings one.
     */
    private void older(RoomEvent.Seen what) {
        Doing doing = what.seen().doing();
        // Told after a spell: its first word, or about a load that the spell came after.
        boolean sinceSpell = sinceSpell();
        word();
        if (doing == Doing.PAUSED) {
            pausedThere(what);
        } else if (doing != Doing.STOPPED && !room.news.beforeOurPause(doing, what.subscribed(), room.now)) {
            // Where a load of ours put the room there, what moves there moved after it.
            room.news = room.news.movedBefore(Math.max(room.spellAt,
                room.news.former().get(what.seen().address()).since()));
            if (sinceSpell) {
                movedSinceSpell(what.seen(), doing);
            }
        }
    }

    private void movedSinceSpell(Observation seen, Doing doing) {
        movedSinceTheSpell();
        openedThere(seen);
        if (doing == Doing.PLAYING && room.owed != null) {
            if (seen.address().equals(room.owed.replaced())) {
                room.playedThere = true;
            } else {
                // Not what the load replaced: gone to from here, as for a report that counts.
                room.playedElsewhere |= notOurs(seen);
            }
        }
    }

    /** Whether what is told now is told after a spell: its first word, or about a load that the spell came after. */
    private boolean sinceSpell() {
        return room.spellAt != RoomFacts.NEVER && (room.awaitingWord || room.spellAt - room.news.sent() >= 0);
    }

    /** Opening, after a spell, on what the load was to replace: movement there, so a stop after it is a person's. */
    private void openedThere(Observation seen) {
        if (seen.doing() == Doing.TRANSITIONING && room.owed != null && seen.address().equals(room.owed.replaced())) {
            room.playedThere = true;
        }
    }

    /**
     * What a late or doubted report shows: moving since the last spell, and nothing else of when. So it counts only
     * where nothing has been seen moving since a spell, and no later than just before the newest press made since:
     * a stop that a read finds is not made newer than a press by it.
     */
    private void movedSinceTheSpell() {
        if (room.spellAt == RoomFacts.NEVER || room.movedAt - room.spellAt > 0) {
            return;
        }
        long pressed = room.wish.pressedAt();
        room.movedAt = pressed != RoomFacts.NEVER && pressed - room.spellAt > 0
            ? Math.min(room.now, pressed - 1) : room.now;
    }

    /**
     * A pause at an address a load replaced, dated just before that load, or the press that made it: so that press is
     * newer, and a restore is not. Only where the room was seen moving before it, and no music press may have come
     * between.
     */
    private void pausedThere(RoomEvent.Seen what) {
        long moved = room.news.moved();
        long pressed = room.wish.musicPressedAt();
        long then = room.news.former().get(what.seen().address()).at() - 1;
        long newer = room.news.looks().pausedAfter();
        // Which came first can't be known, unless a read begun after the press found it not paused yet.
        boolean stands = pressed != RoomFacts.NEVER && pressed - moved >= 0
            && !(newer != RoomFacts.NEVER && newer - room.wish.musicPressedSeq() > 0);
        if (what.first() || moved == RoomFacts.NEVER || stands
                || room.wish.since() != RoomFacts.NEVER && room.wish.since() - then > 0) {
            return;
        }
        room.wish = room.wish.silenceReached().did(Wish.Kind.PAUSE, then);
    }

    /**
     * Held back for a read to say. The doubt is about our load only (section 3): a report that the room plays still
     * shows that it moved, unless it may be from before a pause of our own. It sets that and nothing else.
     */
    private void doubted(RoomEvent.Seen what) {
        Doing doing = what.seen().doing();
        if ((doing == Doing.PLAYING || doing == Doing.TRANSITIONING)
                && !room.news.beforeOurPause(doing, what.subscribed(), room.now)) {
            movedSinceTheSpell();
            room.news = room.news.movedBefore(room.spellAt);
        }
        room.news = room.news.doubting(new News.Report(what.seen(), what.heard(), room.now, what.subscribed()));
    }

    /**
     * A read, which is never old news. The one a doubted report asked for is begun after the call ended: where it
     * agrees, the report dates what it found; where it failed, a stop or pause reported is someone's.
     */
    private void read(RoomEvent.Seen what) {
        News.Report doubted = room.loads.isEmpty() ? room.news.doubted() : null;
        if (doubted != null) {
            room.news = room.news.settled();
        }
        if (!answered(what.seen())) {
            if (doubted != null) {
                takenAsTold(doubted);
            }
            return;
        }
        room.news = room.news.found(what.seen().address()).looked(what.seen().doing(), room.at.seq());
        room.wish = room.wish.readAt(room.now);
        if (room.wish.stopHanded() && playsOurs(what.seen()) && room.now - room.wish.act().at() > 0) {
            // Read playing since that stop: the group was not stopped, and the debt goes on (section 21).
            room.wish = room.wish.withAct(room.wish.act().before());
        }
        stoodWhereItShouldPlay(what.seen());
        if (doubted != null && doubted.seen().doing() == what.seen().doing()
                && doubted.seen().address().equals(what.seen().address())) {
            told = doubted.at();
            look(new RoomEvent.Seen(what.seen(), what.heard(), RoomEvent.From.REPORT, doubted.subscribed()));
        } else {
            look(what);
        }
    }

    /** The read failed: a stop or pause reported stands, and a report that it played said nothing. */
    private void takenAsTold(News.Report doubted) {
        Doing doing = doubted.seen().doing();
        if (doing == Doing.STOPPED || doing == Doing.PAUSED) {
            told = doubted.at();
            look(new RoomEvent.Seen(doubted.seen(), doubted.heard(), RoomEvent.From.REPORT, doubted.subscribed()));
        }
    }

    /**
     * The heir of a group that was moving should be playing, as the playback is handed on. Where the first read since
     * the leaving finds it stopped or paused on that music, the group was stopped (section 21). Opening says nothing.
     */
    private void stoodWhereItShouldPlay(Observation seen) {
        long since = room.shouldPlaySince;
        if (since == RoomFacts.NEVER || !room.leads || room.now - since <= 0
                || seen.doing() == Doing.TRANSITIONING) {
            return;
        }
        room.shouldPlaySince = RoomFacts.NEVER;
        if (!explainedSince(since) && seen.doing() != Doing.PLAYING && (seen.direct() || seen.anyRelay())
                && room.owed != null
                && room.owed.cause() != Restore.Cause.STATION_FAILED && room.owed.cause() != Restore.Cause.LEFT_OVER) {
            room.wish = room.wish.silenceReached().did(Wish.Kind.STOP, room.now);
        }
    }

    /** Whether a press, a start, a load of ours or a spell at this room since then can explain what it is at. */
    private boolean explainedSince(long since) {
        // Away still, or first heard from again only since: the spell was on when the leaver left, or after it.
        boolean away = room.awaitingWord
            || room.spellAt != RoomFacts.NEVER && Math.max(room.spellAt, room.wordAt) - since >= 0;
        boolean asked = room.wish.since() != RoomFacts.NEVER && room.wish.since() - since >= 0;
        return away || asked || room.loadedAt != RoomFacts.NEVER && room.loadedAt - since >= 0;
    }

    /**
     * The room leads this music no more. A STOPPED that still waited for a read was told before the leaving, so it is
     * taken as told: it was the whole group's (section 21).
     */
    void leaving() {
        boolean moving = (room.said == Doing.PLAYING || room.said == Doing.TRANSITIONING) && room.onStation
            && room.owed != null && (room.spellAt == RoomFacts.NEVER || room.movedAt - room.spellAt > 0);
        room.leftMoving = moving ? room.now : RoomFacts.NEVER;
        if (room.leads) {
            room.leftAt = room.now;
            // It is the leaver now: what it was to be found doing as an heir is over.
            room.shouldPlaySince = RoomFacts.NEVER;
        }
        News.Report doubted = room.loads.isEmpty() ? room.news.doubted() : null;
        if (doubted != null && doubted.seen().doing() == Doing.STOPPED) {
            room.news = room.news.settled();
            takenAsTold(doubted);
        }
    }

    private static boolean playsOurs(Observation seen) {
        return (seen.doing() == Doing.PLAYING || seen.doing() == Doing.TRANSITIONING)
            && (seen.direct() || seen.anyRelay());
    }

    private void look(RoomEvent.Seen what) {
        Observation seen = what.seen();
        if (what.from() == RoomEvent.From.REPORT) {
            room.news = room.news.counted(seen);
        }
        // The first word of a new subscription, or of a member come to lead, is a state and no change.
        final boolean first = what.first() || room.newLead;
        room.newLead = false;
        final boolean sinceSpell = sinceSpell();
        final boolean spellWord = word();
        // After the word, which starts the debt's counting again.
        if (sinceSpell) {
            openedThere(seen);
        }
        final Doing was = room.said;
        final Doing wasSettled = room.settled;
        room.said = seen.doing();
        if (seen.doing() != Doing.TRANSITIONING) {
            room.settled = seen.doing();
        }
        paused(seen.doing(), room.at.seq());
        looked(seen);
        movingElsewhere(seen, what.heard());
        moving(seen, what.heard());
        heardAtStart(what);
        if (new RoomDebts(room).landed(seen)) {
            return;
        }
        switch (seen.doing()) {
            case PLAYING -> playingSeen(what, first, wasSettled, spellWord);
            case PAUSED -> pausedSeen(seen, first, was);
            case STOPPED -> stoppedSeen(what, first, was, spellWord);
            case TRANSITIONING -> {
                // Opening says nothing of anyone's doing.
            }
        }
    }

    /** A new run that hears the room playing, or about to, at its start: it is alive. */
    private void heardAtStart(RoomEvent.Seen what) {
        if (what.first() && (what.seen().doing() == Doing.PLAYING || what.seen().doing() == Doing.TRANSITIONING)) {
            room.aliveAt = room.now;
        }
    }

    private void pausedSeen(Observation seen, boolean first, Doing was) {
        if (room.pauseExplains) {
            room.pauseExplains = false;
            return;
        }
        room.playExplains = false;
        room.wish = room.wish.silenceReached();
        // Back from a spell and not seen moving since, a pause on an address of ours is a state and no change.
        if (was != Doing.PAUSED && !first && !(room.facts().unseenSinceSpell() && (seen.anyRelay() || seen.direct()))) {
            room.wish = room.wish.did(Wish.Kind.PAUSE, told);
        }
    }

    /**
     * A stop is ours (our pause, our load not yet answered, or one the debt's cause excuses until a restore of it has
     * been answered), or it is no change, or it is a person's.
     */
    private void stoppedSeen(RoomEvent.Seen what, boolean first, Doing was, boolean spellWord) {
        if (room.pauseExplains) {
            room.pauseExplains = false;
            return;
        }
        boolean stopping = (was == Doing.PLAYING || was == Doing.TRANSITIONING) && !spellWord && !first;
        if (!room.loads.isEmpty() || exempt(what.seen(), what.heard(), stopping)) {
            return;
        }
        room.playExplains = false;
        room.wish = room.wish.silenceReached();
        // A read can't say when: music pressed since it was last heard makes an old stop older than the press.
        boolean older = what.from() == RoomEvent.From.READ && room.owed != null
            && room.facts().otherPressSinceMoving(room.owed);
        if (stopping && !older) {
            room.wish = room.wish.did(Wish.Kind.STOP, told);
        }
    }

    /** Whether PLAYING from what it did before is a person's start: see 3.5 and version 3. */
    private boolean aStart(Doing wasSettled, boolean first) {
        boolean fromQuiet = wasSettled == Doing.STOPPED || wasSettled == Doing.PAUSED;
        boolean oursIsOpen = room.waiting > 0 || room.playExplains;
        return room.wish.last() == Last.SILENCE && fromQuiet && !oursIsOpen
            && (room.wish.actGoverns() || afterAPress(first));
    }

    /** After a silence pressed here: not the first word, and after one that ran, only once seen quiet since. */
    private boolean afterAPress(boolean first) {
        Wish.Press press = room.wish.press();
        return !first && (press.ranAt() == RoomFacts.NEVER || room.quietAt - press.ranAt() >= 0);
    }

    private void playingSeen(RoomEvent.Seen what, boolean first, Doing wasSettled, boolean spellWord) {
        playing(what.seen());
        pay(what.seen(), what.heard());
        if (!first && aStart(wasSettled, spellWord)) {
            room.wish = room.wish.did(Wish.Kind.START, told);
            room.aliveAt = room.now;
        }
        room.playExplains = false;
        room.pauseExplains = false;
    }

    /** Seen going, or our audio reaching it (not moved since a spell: a listener since; an older one may be dead). */
    private void moving(Observation seen, Evidence evidence) {
        boolean audio = evidence.connectedSent() && (evidence.joinedSent() || room.spellAt == RoomFacts.NEVER
            || room.movedAt - room.spellAt > 0);
        if (seen.doing() == Doing.PLAYING || seen.doing() == Doing.TRANSITIONING || audio) {
            room.movedAt = room.now;
        }
    }

    /** Sound of the music: it pays a debt, and is what was last heard. */
    void pay(Observation seen, Evidence evidence) {
        boolean sounds;
        if (room.owed == null) {
            sounds = RoomFacts.heard(seen, evidence);
        } else {
            // A room that no longer leads this music is not where it would sound, and the relay's dies with shutdown.
            // Nor is what the load was to replace, still playing: its load has not been seen (section 1).
            sounds = room.leads && !(room.closing && seen.relayed()) && !Restore.wasThere(seen, room.owed)
                && Restore.sound(room.owed, seen, evidence, room.now);
            if (sounds) {
                room.owed = null;
                room.restoreUntil = RoomFacts.NEVER;
            }
        }
        if (sounds) {
            room.heardAt = room.now;
        }
    }

    private void playing(Observation seen) {
        if (room.owed != null) {
            room.playedThere |= seen.address().equals(room.owed.replaced());
            room.playedElsewhere |= notOurs(seen);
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
        if (!moving || room.owed == null || seen.address() == null || seen.address().isEmpty() || seen.direct()) {
            return;
        }
        if (!seen.anyRelay() || Restore.counted(room.owed, evidence).connectedSent()) {
            room.elsewhere = seen.address();
        }
    }

    /** @param since the place of this look in the one order of what is learned */
    private void paused(Doing doing, long since) {
        if (doing != Doing.PAUSED) {
            room.pausedSince = RoomFacts.NEVER;
        } else if (room.pausedSince == RoomFacts.NEVER) {
            room.pausedSince = since;
        }
    }

    /** W8: something is stopped once for each spell, and not where audio to a listener since shows movement. */
    private boolean dropoutsOwn(Observation seen, Evidence counted, boolean stopping) {
        boolean again = stopping && room.unanswered.isEmpty()
            && room.dropoutStop != RoomFacts.NEVER && room.dropoutStop - room.spellAt > 0;
        boolean own = !again && !seen.address().equals(room.elsewhere)
            && !(counted.joinedSent() && counted.connectedSent());
        room.dropoutStop = own && stopping ? room.now : room.dropoutStop;
        return own;
    }

    /** The stops that are nobody's doing: the row decides at the next read. */
    private boolean exempt(Observation seen, Evidence evidence, boolean stopping) {
        if (room.owed == null || room.owed.restored()) {
            return false;
        }
        Evidence counted = Restore.counted(room.owed, evidence);
        return switch (room.owed.cause()) {
            case STATION_FAILED, LEFT_OVER -> true;
            // Back and seen going elsewhere, what follows there is a person's; on ours it can't be told (W8).
            case OUT_OF_REACH -> dropoutsOwn(seen, counted, stopping);
            case LISTENER_LOST -> counted.ending() != Ended.BY_SPEAKER;
            case LOADED -> room.owed.by() == RoomEvent.By.MOVE && seen.relayed() && !counted.joined();
            case PRESSED, HANDED_BACK -> false;
        };
    }
}
