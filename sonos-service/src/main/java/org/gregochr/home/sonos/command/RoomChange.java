package org.gregochr.home.sonos.command;

import java.util.HashSet;
import java.util.Set;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Ended;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.Restore.Observation;
import org.gregochr.home.sonos.command.Restore.Owed;
import org.gregochr.home.sonos.command.RoomFacts.Last;

/** A {@link RoomFacts} being changed by one {@link RoomEvent}. */
final class RoomChange {

    private Last last;
    private boolean reached;
    private boolean stopSeen;
    private long silencedAt;
    private long pressedAt;
    private boolean asked;
    private long heardAt;
    private boolean stoppedSincePress;
    private boolean undone;
    private Owed owed;
    private boolean playedThere;
    private boolean playedElsewhere;
    private long pausedSince;
    private int missed;
    private long followsSince;
    private long regroupedAt;
    private boolean leads;
    private boolean commandWaiting;
    private boolean judging;
    private boolean closing;
    private boolean resigned;
    private boolean awaitingWord;
    private long wordAt;
    private final Set<String> unanswered;
    private Doing said;
    private long event;
    private Owed before;
    private long restoreUntil;

    RoomChange(RoomFacts facts) {
        last = facts.last();
        reached = facts.reached();
        stopSeen = facts.stopSeen();
        silencedAt = facts.silencedAt();
        pressedAt = facts.pressedAt();
        asked = facts.asked();
        heardAt = facts.heardAt();
        stoppedSincePress = facts.stoppedSincePress();
        undone = facts.undone();
        owed = facts.owed();
        playedThere = facts.playedThere();
        playedElsewhere = facts.playedElsewhere();
        pausedSince = facts.pausedSince();
        missed = facts.missed();
        followsSince = facts.followsSince();
        regroupedAt = facts.regroupedAt();
        leads = facts.leads();
        commandWaiting = facts.commandWaiting();
        judging = facts.judging();
        closing = facts.closing();
        resigned = facts.resigned();
        awaitingWord = facts.awaitingWord();
        wordAt = facts.wordAt();
        unanswered = new HashSet<>(facts.unanswered());
        said = facts.said();
        event = facts.event();
        before = facts.before();
        restoreUntil = facts.restoreUntil();
    }

    RoomFacts facts() {
        return new RoomFacts(last, reached, stopSeen, silencedAt, pressedAt, asked, heardAt, stoppedSincePress, undone,
            owed, playedThere, playedElsewhere, pausedSince, missed, followsSince, regroupedAt, leads,
            commandWaiting, judging, closing, resigned, awaitingWord, wordAt, unanswered, said, event, before,
            restoreUntil);
    }

    void apply(RoomEvent what, long now) {
        switch (what) {
            case RoomEvent.Press press -> press(press, now);
            case RoomEvent.LoadSent load -> load(load, now);
            case RoomEvent.Answered answer -> answered(answer, now);
            case RoomEvent.PlainPlay play -> plainPlay(play, now);
            case RoomEvent.Report report -> report(report, now);
            case RoomEvent.Read read -> read(read.seen(), now);
            case RoomEvent.Judged judged -> judged(judged, now);
            case RoomEvent.Offline offline -> offline(offline, now);
            case RoomEvent.Closing shut -> closing(shut, now);
            default -> applyRest(what, now);
        }
    }

    /** What the service itself says of the room. */
    private void applyRest(RoomEvent what, long now) {
        switch (what) {
            case RoomEvent.Waiting waiting -> commandWaiting = waiting.is();
            case RoomEvent.Judging is -> judging = is.is();
            case RoomEvent.Regrouped group -> {
                leads = group.leads();
                regroupedAt = now;
            }
            case RoomEvent.Inherit inherit -> inherit(inherit.from());
            case RoomEvent.Left left -> left(left, now);
            case RoomEvent.Restoring _ -> restoring();
            default -> throw new IllegalStateException("handled above: " + what);
        }
    }

    private void press(RoomEvent.Press press, long now) {
        if (!press.music()) {
            silence(press.ran(), false, now);
            return;
        }
        last = Last.MUSIC;
        stopSeen = false;
        pressedAt = now;
        asked = true;
        stoppedSincePress = false;
        undone = false;
        resigned = false;
    }

    /** Silence is wanted; {@code stop} says it was a stop seen made at the speaker, which alone may be undone. */
    private void silence(boolean reachedSpeaker, boolean stop, long at) {
        last = Last.SILENCE;
        reached = reachedSpeaker;
        stopSeen = stop;
        silencedAt = at;
    }

    /** Whether a new event starts the debt's age again: it has sounded since it was made. */
    private boolean soundedSinceMade() {
        return owed != null && heardAt != RoomFacts.NEVER && heardAt - owed.madeAt() >= 0;
    }

    private void load(RoomEvent.LoadSent load, long now) {
        before = owed;
        boolean own = load.by() == RoomEvent.By.RESTORE && owed != null;
        int tries = own ? owed.tries() + 1 : 0;
        long due = own ? now + Restore.waitAfter(tries).toNanos()
            : RoomFacts.firstDue(Cause.LOADED, load.loaded(), now);
        owed = new Owed(load.key(), own ? owed.cause() : Cause.LOADED, own ? owed.madeAt() : now, now, due, tries,
            load.loaded(), Delivery.UNSURE, own ? owed.by() : load.by(),
            load.replacedPlaying(), load.address(), load.replaced(),
            own && owed.restored());
        if (own) {
            restoreUntil = due;
        }
        asked = false;
        resigned = false;
        since();
    }

    /** What is counted from the debt's {@code from} starts again. */
    private void since() {
        playedThere = false;
        playedElsewhere = false;
        followsSince = RoomFacts.NEVER;
    }

    private void answered(RoomEvent.Answered answer, long now) {
        if (answer.how() == null) {
            // It certainly never arrived: the whole debt is as it was.
            owed = before;
            return;
        }
        if (owed == null) {
            return;
        }
        owed = owed.answered(answer.how());
        if (answer.how() == Delivery.ANSWERED && !answer.failed() && owed.tries() > 0) {
            owed = owed.restoreAnswered();
        }
        if (answer.failed()) {
            owed = owed.dueAt(now);
            restoreUntil = RoomFacts.NEVER;
        }
        if (answer.how() == Delivery.UNSURE) {
            unanswered.add(owed.address());
        } else {
            unanswered.remove(owed.address());
        }
    }

    private void plainPlay(RoomEvent.PlainPlay play, long now) {
        if (play.loaded() != Loaded.RELAY && (owed == null || !owed.key().equals(play.key()))) {
            return;
        }
        owed = new Owed(play.key(), Cause.PRESSED, now, now, RoomFacts.firstDue(Cause.PRESSED, play.loaded(), now), 0,
            play.loaded(), Delivery.ANSWERED, RoomEvent.By.PRESS, false, play.address(), null, false);
        asked = false;
        since();
    }

    /** The first thing a speaker says after it was out of reach: what an out of reach debt counts from. */
    private void word(long now) {
        if (!awaitingWord) {
            return;
        }
        awaitingWord = false;
        wordAt = now;
        if (owed != null && owed.cause() == Cause.OUT_OF_REACH) {
            owed = owed.because(Cause.OUT_OF_REACH, now,
                dueNoEarlier(RoomFacts.firstDue(Cause.OUT_OF_REACH, owed.loaded(), now)));
            since();
        }
    }

    private long dueNoEarlier(long due) {
        return restoreUntil != RoomFacts.NEVER && restoreUntil - due > 0 ? restoreUntil : due;
    }

    /** An address sent without an answer, found stopped on the speaker: the load has landed. */
    private boolean landed(Observation seen, long now) {
        if (seen.address() == null || seen.doing() != Doing.STOPPED || !unanswered.remove(seen.address())) {
            return false;
        }
        Loaded loaded = seen.relayed() ? Loaded.RELAY : Loaded.DIRECT;
        String key = owed == null ? "" : owed.key();
        owed = new Owed(key, Cause.LOADED, now, now, RoomFacts.firstDue(Cause.LOADED, loaded, now), 0, loaded,
            Delivery.ANSWERED, null, false, seen.address(), null, false);
        since();
        return true;
    }

    private void playing(Observation seen) {
        if (owed != null) {
            playedThere |= seen.address().equals(owed.replaced());
            playedElsewhere |= !seen.relayed() && !seen.direct() && !seen.address().isEmpty();
        }
    }

    private void report(RoomEvent.Report report, long now) {
        Observation seen = report.seen();
        word(now);
        Doing was = said;
        said = seen.doing();
        paused(seen.doing(), now);
        if (landed(seen, now)) {
            return;
        }
        switch (seen.doing()) {
            case PLAYING -> reportedPlaying(seen, report.heard(), was, now);
            case PAUSED -> {
                if (last != Last.SILENCE && was != Doing.PAUSED) {
                    silence(true, false, now);
                }
            }
            case STOPPED -> reportedStopped(seen, report, was, now);
            case TRANSITIONING -> {
                // Opening says nothing of anyone's doing.
            }
        }
    }

    private void reportedStopped(Observation seen, RoomEvent.Report report, Doing was, long now) {
        stoppedSincePress = true;
        boolean stop = was == Doing.PLAYING || was == Doing.TRANSITIONING;
        if (!stop || report.ours() || exempt(seen, report.heard())) {
            return;
        }
        if (last != Last.SILENCE || !reached) {
            silence(true, true, now);
        } else if (stopSeen) {
            // A second one: whoever stopped it the first time, this is a person's.
            undone = true;
        }
    }

    private void paused(Doing doing, long now) {
        if (doing != Doing.PAUSED) {
            pausedSince = RoomFacts.NEVER;
        } else if (pausedSince == RoomFacts.NEVER) {
            pausedSince = now;
        }
    }

    private void reportedPlaying(Observation seen, Evidence evidence, Doing was, long now) {
        playing(seen);
        boolean sounds = RoomFacts.heard(seen, evidence);
        // A room that no longer leads this music is not where it would sound.
        if (leads && owed != null && Restore.sound(owed, seen, evidence, now)) {
            owed = null;
            sounds = true;
        }
        if (sounds) {
            heardAt = now;
            resigned = false;
        }
        if (last == Last.SILENCE && was != null && was != Doing.PLAYING) {
            // A start seen in the app.
            last = Last.MUSIC;
            stopSeen = true;
            resigned = false;
        }
    }

    /** The stops that are nobody's doing: the row decides at the next read. */
    private boolean exempt(Observation seen, Evidence evidence) {
        if (owed == null || owed.restored()) {
            return false;
        }
        return switch (owed.cause()) {
            case STATION_FAILED, LEFT_OVER -> true;
            case LISTENER_LOST -> evidence.ending() != Ended.BY_SPEAKER;
            case OUT_OF_REACH -> true;
            case LOADED -> owed.by() == RoomEvent.By.MOVE && seen.relayed() && !evidence.joined();
            case PRESSED -> false;
            case HANDED_BACK -> false;
        };
    }

    private void read(Observation seen, long now) {
        if (seen.address() == null) {
            missed++;
            return;
        }
        missed = 0;
        word(now);
        judging = false;
        if (!seen.address().startsWith("x-rincon:")) {
            followsSince = RoomFacts.NEVER;
        } else if (followsSince == RoomFacts.NEVER) {
            followsSince = now;
        }
        paused(seen.doing(), now);
        if (seen.doing() == Doing.STOPPED) {
            stoppedSincePress = true;
        }
        if (!landed(seen, now) && seen.doing() == Doing.PLAYING) {
            playing(seen);
        }
    }

    private void judged(RoomEvent.Judged judged, long now) {
        if (judged.number() == event || last == Last.SILENCE || resigned) {
            return;
        }
        event = judged.number();
        Cause cause = judged.cause();
        long due = dueNoEarlier(RoomFacts.firstDue(cause, judged.loaded(), now));
        if (owed == null || soundedSinceMade()) {
            owed = new Owed(judged.key(), cause, now, now, due, 0, judged.loaded(), Delivery.ANSWERED, null,
                false, judged.address(), null, false);
        } else {
            owed = owed.because(cause, now, due);
        }
        since();
    }

    private void offline(RoomEvent.Offline offline, long now) {
        boolean ours = offline.address() != null
            && (offline.doing() == Doing.PLAYING || offline.doing() == Doing.TRANSITIONING);
        if (ours && last != Last.SILENCE && !resigned) {
            if (owed == null || soundedSinceMade()) {
                owed = new Owed(offline.key(), Cause.OUT_OF_REACH, now, now, now + Restore.OWED_FOR, 0,
                    offline.loaded(), Delivery.ANSWERED, null, false, offline.address(), null, false);
            } else {
                owed = owed.because(Cause.OUT_OF_REACH, now, now + Restore.OWED_FOR);
            }
            since();
        }
        awaitingWord = true;
    }

    private void closing(RoomEvent.Closing shut, long now) {
        closing = true;
        boolean sounding = shut.address() != null && (said == Doing.PLAYING || said == Doing.TRANSITIONING);
        if (owed == null && sounding && last != Last.SILENCE) {
            owed = new Owed(shut.key(), Cause.HANDED_BACK, now, now, now, 0, shut.loaded(), Delivery.ANSWERED,
                null, false, shut.address(), null, false);
            since();
        }
    }

    /** The debt, and the intents, of the room that led this music before: the later intent wins. */
    private void inherit(RoomFacts from) {
        long mine = Math.max(pressedAt, silencedAt);
        long theirs = Math.max(from.pressedAt(), from.silencedAt());
        boolean ownPressWins = pressedAt != RoomFacts.NEVER && pressedAt - theirs > 0;
        if (!ownPressWins && theirs - mine > 0) {
            last = from.last();
            reached = from.reached();
            stopSeen = from.stopSeen();
            silencedAt = from.silencedAt();
            pressedAt = from.pressedAt();
            asked = from.asked();
            stoppedSincePress = from.stoppedSincePress();
            undone = from.undone();
        }
        heardAt = Math.max(heardAt, from.heardAt());
        take(from, ownPressWins);
    }

    private void take(RoomFacts from, boolean ownPressWins) {
        Owed handed = from.owed();
        if (handed == null || owed != null && (ownPressWins || !owed.key().equals(handed.key()))) {
            return;
        }
        owed = owed == null ? handed
            : handed.aged(Math.min(handed.madeAt(), owed.madeAt()), Math.max(handed.tries(), owed.tries()));
        unanswered.addAll(from.unanswered());
    }

    private void left(RoomEvent.Left left, long now) {
        owed = null;
        if (left.why() == Restore.Why.PAID) {
            heardAt = now;
        }
        if (left.why().resigns()) {
            resigned = true;
        }
        // A silence dated from before the read: a press made since is later.
        if (left.why().silences() && (pressedAt == RoomFacts.NEVER || pressedAt - left.readAt() <= 0)) {
            silence(true, false, left.readAt());
        }
    }

    /** A restore is going out: for a room seen stopped since the press, the one stop to undo is used up. */
    private void restoring() {
        undone |= stoppedSincePress;
        if (last == Last.SILENCE) {
            last = Last.MUSIC;
        }
    }
}
