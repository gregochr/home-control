package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.List;

/**
 * Whether a room's music comes back (docs/STEP-11.md 3.5): a pure function of what is wanted of the room, what it is
 * owed, what its speaker says now and what the relay has seen of its listeners. The shell around it takes the
 * coordinator's lock, reads the speaker and the relay, asks, applies the answer and sends, and asks again with the
 * same observation and a fresh intent right before the send. Nothing outside it decides whether music comes back.
 * No I/O, no locks, no clock, no logger and no state; every input has exactly one answer.
 */
final class Restore {

    /** How long a debt lasts from when it is made. */
    static final long OWED_FOR = Duration.ofMinutes(10).toNanos();
    /** The most tries at starting a room again. */
    static final int TRIES = 5;

    private static final List<Duration> WAITS = List.of(Duration.ofSeconds(10), Duration.ofSeconds(20),
        Duration.ofSeconds(40), Duration.ofSeconds(80), Duration.ofSeconds(160), Duration.ofSeconds(200));

    private Restore() {
    }

    /** The last thing wanted of the room. */
    enum Last { MUSIC, SILENCE, NONE }

    /**
     * What has been asked or seen of the room.
     *
     * @param last the last intent
     * @param reachedSpeaker for silence: whether it reached the speaker
     * @param byApp for silence: whether it was seen made in the Sonos app
     * @param commandWaiting whether a command is accepted and not yet run, for any room of the group
     * @param stopBeingJudged whether a stop seen is still to be judged
     * @param musicJustAsked whether music was asked under 10 s ago with nothing loaded since
     * @param quickStop whether the silence is a stop in the app that may be undone: within 30 s of a press whose music
     *     was never seen, and not yet undone for that press
     */
    record Intent(Last last, boolean reachedSpeaker, boolean byApp, boolean commandWaiting, boolean stopBeingJudged,
                  boolean musicJustAsked, boolean quickStop) {
    }

    /** Why a room is owed. */
    enum Cause { LOADED, STATION_FAILED, LEFT_OVER, OUT_OF_REACH, LISTENER_LOST }

    /** Which of its two addresses a room was loaded with. */
    enum Loaded { RELAY, DIRECT }

    /** Whether the load had a sure answer, or timed out or was reset. */
    enum Sureness { SURE, UNSURE }

    /**
     * Music a room is owed.
     *
     * @param key the favourite and its version
     * @param cause why
     * @param madeAt when the debt was made, as a ticker reading
     * @param due when the present wait is over
     * @param tries the tries made
     * @param loaded the address it was loaded with
     * @param answer how that load was answered
     * @param replacedIsDirect whether the address that load replaced is the station's own
     */
    record Owed(String key, Cause cause, long madeAt, long due, int tries, Loaded loaded, Sureness answer,
                boolean replacedIsDirect) {
    }

    /** What the address a speaker shows is to the debt. */
    enum Shown { NO_ANSWER, OWED_RELAY, OWN_DIRECT, REPLACED, OTHER, UNREADABLE }

    /** What a speaker says it does. */
    enum Doing { PLAYING, TRANSITIONING, PAUSED, STOPPED }

    /**
     * A fresh read of the speaker.
     *
     * @param shown the address; with {@code NO_ANSWER} the rest says nothing
     * @param doing the transport state
     * @param firstWordAfterSpell whether this is the first word after a spell out of reach
     * @param musicSeenSinceLoad whether the music has been seen playing since the load
     */
    record Observation(Shown shown, Doing doing, boolean firstWordAfterSpell, boolean musicSeenSinceLoad) {
    }

    /** How the last connection of the room's listeners ended. */
    enum Ended { BY_SPEAKER, STUCK, STATION, NONE }

    /**
     * What the relay has seen of listeners that may be the room's.
     *
     * @param connectedSinceLoad whether one has connected since the load
     * @param audioSent whether audio has been sent since the load, or out of reach since the speaker's first word
     * @param connectedNow whether one is connected now
     * @param lastEnding how the last connection ended
     */
    record Evidence(boolean connectedSinceLoad, boolean audioSent, boolean connectedNow, Ended lastEnding) {
    }

    /** Why a debt ends. */
    enum Why {
        NOTHING_OWED, SILENCED, EXPIRED, CHOSEN_ELSE, PAUSED, STOPPED_BY_PERSON, PAID, GAVE_UP;

        /** Whether ending so also writes a silence down. */
        boolean silences() {
            return this == PAUSED || this == STOPPED_BY_PERSON;
        }
    }

    /** The one answer. */
    sealed interface Decision {
    }

    /** Load the station's own address with Play. */
    record Send() implements Decision {
    }

    /** Nothing is sent and no try counted; ask again, at {@code until} at the latest. */
    record Wait(long until) implements Decision {
    }

    /** The debt ends. */
    record Leave(Why why) implements Decision {
    }

    /** How long the load made by the try numbered {@code tries} is given; the first load is numbered 0. */
    static Duration waitAfter(int tries) {
        return WAITS.get(Math.min(tries, TRIES));
    }

    /**
     * Decides, by the first rule that fits.
     *
     * @param intent what is wanted
     * @param owed what is owed, or null
     * @param seen what the speaker says
     * @param heard what the relay has seen
     * @param now the ticker reading
     * @return the answer
     */
    static Decision decide(Intent intent, Owed owed, Observation seen, Evidence heard, long now) {
        if (owed == null) {
            return new Leave(Why.NOTHING_OWED);
        }
        if (now - owed.madeAt() >= OWED_FOR) {
            return new Leave(Why.EXPIRED);
        }
        Decision wanted = wanted(intent, owed, seen, now);
        if (wanted != null) {
            return wanted;
        }
        Decision address = address(owed, seen, now);
        if (address != null) {
            return address;
        }
        Why over = over(intent, owed, seen, heard);
        if (over != null) {
            return new Leave(over);
        }
        if (now - owed.due() < 0) {
            return new Wait(owed.due());
        }
        return owed.tries() >= TRIES ? new Leave(Why.GAVE_UP) : new Send();
    }

    /** What the intent and the speaker's silence say, before anything of what it holds; null if nothing. */
    private static Decision wanted(Intent intent, Owed owed, Observation seen, long now) {
        boolean answered = seen.shown() != Shown.NO_ANSWER;
        if (intent.last() == Last.SILENCE) {
            if (intent.reachedSpeaker()) {
                if (!intent.quickStop()) {
                    return new Leave(Why.SILENCED);
                }
            } else {
                return answered ? new Leave(Why.SILENCED) : new Wait(owed.madeAt() + OWED_FOR);
            }
        }
        boolean waits = intent.commandWaiting() || intent.stopBeingJudged() || intent.musicJustAsked();
        return waits || !answered || seen.shown() == Shown.UNREADABLE ? new Wait(now) : null;
    }

    /** What the address shown says; null if it lets the load go on. */
    private static Decision address(Owed owed, Observation seen, long now) {
        boolean ownForRelay = seen.shown() == Shown.OWN_DIRECT && owed.loaded() == Loaded.RELAY;
        if (seen.shown() == Shown.OTHER || ownForRelay && owed.answer() == Sureness.SURE) {
            return new Leave(Why.CHOSEN_ELSE);
        }
        boolean before = seen.shown() == Shown.REPLACED || ownForRelay && owed.replacedIsDirect();
        boolean atRest = seen.doing() == Doing.PLAYING || seen.doing() == Doing.PAUSED;
        if (before && atRest && owed.answer() == Sureness.UNSURE) {
            return now - owed.due() < 0 ? new Wait(owed.due()) : new Leave(Why.CHOSEN_ELSE);
        }
        return null;
    }

    /** Why the debt is over, by what the speaker does; null if it is not. */
    private static Why over(Intent intent, Owed owed, Observation seen, Evidence heard) {
        if (seen.doing() == Doing.PAUSED) {
            return Why.PAUSED;
        }
        if (seen.doing() == Doing.PLAYING) {
            boolean direct = seen.shown() == Shown.OWN_DIRECT && owed.loaded() == Loaded.DIRECT;
            return direct || seen.shown() == Shown.OWED_RELAY && heard.audioSent() ? Why.PAID : null;
        }
        if (seen.doing() != Doing.STOPPED || seen.firstWordAfterSpell()) {
            return null;
        }
        boolean heardAndStopped = seen.musicSeenSinceLoad() && heard.connectedSinceLoad() && !intent.quickStop();
        boolean hungUp = owed.cause() == Cause.LISTENER_LOST && heard.lastEnding() == Ended.BY_SPEAKER;
        return heardAndStopped || hungUp ? Why.STOPPED_BY_PERSON : null;
    }
}
