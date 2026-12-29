package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Set;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.Restore.Observation;
import org.gregochr.home.sonos.command.Restore.Owed;

/**
 * What is known of one room's music over time, as a value: what was wanted, what it is owed and what was seen since.
 * No I/O and no clock: each thing learned is a {@link RoomEvent}, and gives the next facts. {@link Restore#decide} is
 * asked with them.
 *
 * @param last the last intent
 * @param reached whether a silence reached the speaker
 * @param stopSeen whether the silence is a stop seen made in the app or on the speaker
 * @param silencedAt when the last silence was asked or seen
 * @param pressedAt when music was last pressed, accepted or refused
 * @param asked whether it was pressed with nothing loaded since
 * @param heardAt when the music was last heard
 * @param stoppedSincePress whether it has been seen stopped since that press
 * @param undone whether the one stop after that press has been used up
 * @param owed the debt, or null
 * @param playedThere whether what a load was to replace has been seen playing since
 * @param playedElsewhere whether something else has been seen playing since a spell began
 * @param pausedSince since when it is known to be paused
 * @param missed reads not answered, one after another
 * @param followsSince since when it is read following another player
 * @param regroupedAt when its group last changed
 * @param leads whether it leads this music
 * @param commandWaiting whether a command for the group is accepted and not run
 * @param judging whether a stop is being judged
 * @param closing whether shutdown has begun
 * @param resigned whether nothing is owed it until someone wants something of it
 * @param awaitingWord whether it has been out of reach and not yet heard from
 * @param wordAt when it was first heard from after the last spell
 * @param unanswered addresses sent without an answer, which may yet land
 * @param said what it last reported
 * @param event the last judgement that made a debt, so that one makes it once
 * @param before the debt before the load now under way
 * @param restoreUntil when the last restore's wait ends
 */
record RoomFacts(Last last, boolean reached, boolean stopSeen, long silencedAt, long pressedAt, boolean asked,
                 long heardAt, boolean stoppedSincePress, boolean undone, Owed owed,
                 boolean playedThere, boolean playedElsewhere, long pausedSince, int missed, long followsSince,
                 long regroupedAt, boolean leads, boolean commandWaiting, boolean judging, boolean closing,
                 boolean resigned, boolean awaitingWord, long wordAt, Set<String> unanswered, Doing said, long event,
                 Owed before, long restoreUntil) {

    /** A moment that never was. */
    static final long NEVER = Long.MIN_VALUE / 2;
    /** How long after a press a stop in the app may be undone once. */
    static final long QUICK = Duration.ofSeconds(30).toNanos();
    private static final long FIRST_RELAY = Duration.ofSeconds(5).toNanos();

    /** The last thing wanted of the room. */
    enum Last { MUSIC, SILENCE, NONE }

    RoomFacts {
        unanswered = Set.copyOf(unanswered);
    }

    /** A room of which nothing is known. */
    static RoomFacts fresh() {
        return new RoomFacts(Last.NONE, false, false, NEVER, NEVER, false, NEVER, false, false, null, false,
            false, NEVER, 0, NEVER, NEVER, true, false, false, false, false, false, NEVER, Set.of(), null, 0, null,
            NEVER);
    }

    /** Whether the silence is a stop that may be undone: within 30 s of a press whose music was not heard. */
    boolean quickStop() {
        return last == Last.SILENCE && stopSeen && !undone && pressedAt != NEVER && !heardSincePress()
            && silencedAt - pressedAt >= 0 && silencedAt - pressedAt <= QUICK;
    }

    /** Whether the music has been heard since it was last pressed. */
    boolean heardSincePress() {
        return heardAt != NEVER && pressedAt != NEVER && heardAt - pressedAt >= 0;
    }

    /** Whether the speaker has been heard from since the silence. */
    boolean wordSinceSilence() {
        return wordAt != NEVER && wordAt - silencedAt >= 0;
    }

    /**
     * Whether music was pressed since it was last heard, the debt's own press (the one that made it) and any before
     * that not counted: a stop found by a read may then be older than the press.
     */
    boolean otherPressSinceHeard(Owed debt) {
        boolean lastIsOwn = debt.by() == RoomEvent.By.PRESS && pressedAt - debt.madeAt() <= 0;
        return !lastIsOwn && pressedSinceHeard();
    }

    /** Whether music was pressed since it was last heard. */
    private boolean pressedSinceHeard() {
        return pressedAt != NEVER && pressedAt - heardAt > 0;
    }

    /** Whether it is known to have been paused since before the last press for music. */
    boolean pausedBeforePress() {
        return pausedSince != NEVER && pressedAt != NEVER && pressedAt - pausedSince > 0;
    }

    /** When a debt first becomes due, by its cause and address. */
    static long firstDue(Cause cause, Loaded loaded, long from) {
        return switch (cause) {
            case LOADED, PRESSED -> from + (loaded == Loaded.RELAY ? FIRST_RELAY : Restore.SETTLE);
            case OUT_OF_REACH -> from + Restore.SETTLE;
            case STATION_FAILED, LISTENER_LOST, LEFT_OVER, HANDED_BACK -> from;
        };
    }

    /** Whether this is the sound of music: on the relay's address, only with audio sent to one connected. */
    static boolean heard(Observation seen, Evidence evidence) {
        return seen.doing() == Doing.PLAYING && (!seen.relayed() || evidence.connectedSent());
    }

    /**
     * The next facts.
     *
     * @param what what was learned
     * @param now the ticker reading
     * @return the facts then
     */
    RoomFacts on(RoomEvent what, long now) {
        RoomChange next = new RoomChange(this);
        next.apply(what, now);
        return next.facts();
    }
}
