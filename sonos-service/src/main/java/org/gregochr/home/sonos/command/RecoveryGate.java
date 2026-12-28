package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.PlayerId;

/**
 * The one place that answers "may this recovery load this room now?" (docs/STEP-11.md 3.5). Every recovery carries the
 * stamp of what it recovers, and a play, pause or stop that has run since refuses it; one that is still to run makes it
 * wait.
 */
final class RecoveryGate {

    /** How long after a load a first report of stopped is still taken for a speaker that never played. */
    static final Duration START_WITHIN = Duration.ofSeconds(30);
    /** How long a debt lasts from when it is made: a room offline for hours never starts by itself. */
    static final Duration OWED_FOR = Duration.ofMinutes(10);

    /**
     * What a recovery recovers.
     *
     * @param since the load not yet heard, or the moment the station went silent
     * @param unheard whether it is a load not yet heard, or a debt: seeing the room play pays it, and it expires
     * @param play the play it is all of, or null for the last music asked of the player
     * @param made when the debt was made, or the load sent
     */
    record Cause(Mark since, boolean unheard, Mark play, long made) {

        /** A load that has not been heard. */
        static Cause load(Mark sent) {
            return new Cause(sent, true, null, sent.at());
        }
    }

    /** How long a press of play is given to bring the music before anything is loaded under it. */
    static final Duration PRESS_WAIT = Duration.ofSeconds(10);

    private final CommandCounts counts;
    private final RelayPlays plays;
    private final Predicate<CommandId> unfinished;
    private final LongSupplier ticker;

    RecoveryGate(CommandCounts counts, RelayPlays plays, Predicate<CommandId> unfinished, LongSupplier ticker) {
        this.counts = counts;
        this.plays = plays;
        this.unfinished = unfinished;
        this.ticker = ticker;
    }

    /** The recovery of what {@code cause} says, on the player that leads the group now. */
    Recovery recovery(PlayerId holder, Cause cause) {
        return new Recovery() {
            @Override
            public Recovery.Answer ask() {
                return RecoveryGate.this.ask(holder, cause);
            }

            @Override
            public void starting() {
                Cause now = from(holder, cause);
                Mark play = playOf(holder, now);
                plays.rooms().of(holder).speaker.stoppedByAnother(play.seq())
                    .ifPresent(stop -> plays.rooms().undone(play.seq(), stop.seq()));
            }
        };
    }

    /** For a room an earlier run left on the relay: any play, pause or stop since the start stops it being started. */
    Recovery leftOver(PlayerId holder) {
        return () -> {
            if (waiting(holder)) {
                return Recovery.Answer.WAIT;
            }
            counts.settle(unfinished);
            return counts.silenced(holder).filter(last -> last.seq() > asked(holder)).isPresent()
                ? Recovery.Answer.HUSH : Recovery.Answer.START;
        };
    }

    /** Whether a play, pause or stop of the player's group is still to run. */
    boolean waiting(PlayerId holder) {
        return counts.pending(holder, unfinished);
    }

    Recovery.Answer ask(PlayerId holder, Cause cause) {
        if (waiting(holder) || justPressed(holder, cause.since().seq())) {
            return Recovery.Answer.WAIT;
        }
        if (told(holder, cause)) {
            return Recovery.Answer.SILENCED;
        }
        if (stopRefuses(holder, cause)) {
            return Recovery.Answer.SILENCED;
        }
        return cause.unheard() && over(holder, cause) ? Recovery.Answer.NO : Recovery.Answer.START;
    }

    /** The last time music was asked of the player after the mark numbered {@code after}. */
    Optional<Mark> press(PlayerId holder, long after) {
        return counts.sounded(holder, after);
    }

    /** How much of its ten seconds a press of play has left. */
    Duration remaining(Mark press) {
        Duration left = PRESS_WAIT.minusNanos(ticker.getAsLong() - press.at());
        return left.isNegative() ? Duration.ZERO : left;
    }

    /** Whether music was asked after {@code after}, and too lately to load anything under it. */
    boolean justPressed(PlayerId holder, long after) {
        return press(holder, after)
            .filter(press -> ticker.getAsLong() - press.at() < Ticker.nanos(PRESS_WAIT)).isPresent();
    }

    /**
     * What a recovery recovers, as things stand: music asked for after it, with nothing new loaded (a new load has a
     * recovery of its own), asks for that music anew: it is owed from then, its age and its rules for a stop with it.
     */
    private Cause from(PlayerId holder, Cause cause) {
        return press(holder, cause.since().seq())
            .map(press -> new Cause(press, cause.unheard(), press, press.at()))
            .orElse(cause);
    }

    /** The number of the last time music was asked of the player, or zero. */
    private long asked(PlayerId holder) {
        return press(holder, 0).map(Mark::seq).orElse(0L);
    }

    /** Whether silence has been asked of the player since, and no music after it. */
    boolean told(PlayerId holder, Cause cause) {
        counts.settle(unfinished);
        Cause now = from(holder, cause);
        long asked = asked(holder);
        return counts.silenced(holder).filter(last -> last.seq() > asked)
            .filter(last -> last.seq() > now.since().seq()
                || !now.unheard() && last.at() - now.since().at() > 0).isPresent();
    }

    /** Whether nothing is left of a load not yet heard: paid, too old, or stopped as only a person would. */
    boolean over(PlayerId holder, Cause cause) {
        Cause now = from(holder, cause);
        return plays.rooms().of(holder).speaker.seenSince(now.since()) || expired(holder, cause)
            || stopRefuses(holder, cause);
    }

    /** Whether a load or a debt is too old to start anything. */
    boolean expired(PlayerId holder, Cause cause) {
        return ticker.getAsLong() - from(holder, cause).made() >= Ticker.nanos(OWED_FOR);
    }

    /** The play a recovery is all of. */
    private Mark playOf(PlayerId holder, Cause cause) {
        return cause.play() != null ? cause.play() : press(holder, 0).orElse(cause.since());
    }

    /**
     * Whether someone else's stop of the room since the play rules out starting it: more than 30 s after the play, or
     * the play has had one stop undone already. The one undone may be tried again.
     */
    private boolean stopRefuses(PlayerId holder, Cause cause) {
        Mark play = playOf(holder, from(holder, cause));
        return plays.rooms().of(holder).speaker.stoppedByAnother(play.seq())
            .filter(stop -> stop.at() - play.at() > Ticker.nanos(START_WITHIN)
                || !plays.rooms().mayUndo(play.seq(), stop.seq()))
            .isPresent();
    }
}
