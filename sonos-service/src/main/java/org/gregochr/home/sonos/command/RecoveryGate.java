package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.PlayerId;

/**
 * The one place that answers "may this recovery load this room now?" (docs/STEP-11.md 3.5). The room's last intent
 * decides: after silence nothing starts it, but that a stop seen in the app may be undone once, soon after a play not
 * yet seen playing. A play, pause or stop still to run makes it wait.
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
     * @param made when the debt was made, or the load sent
     */
    record Cause(Mark since, boolean unheard, long made) {

        /** A load that has not been heard. */
        static Cause load(Mark sent) {
            return new Cause(sent, true, sent.at());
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
                counts.intent(holder).filter(held -> mayUndo(held)).ifPresent(held -> {
                    plays.rooms().undone(held.play().at().seq(), held.last().at().seq());
                    counts.undoStop(holder);
                });
            }
        };
    }

    /** For a room an earlier run left on the relay: any silence since the start stops it being started. */
    Recovery leftOver(PlayerId holder) {
        return () -> waiting(holder) ? Recovery.Answer.WAIT : quiet(holder);
    }

    /** Whether a load for a room that was playing may play it. */
    Recovery.Answer quiet(PlayerId holder) {
        return counts.silent(holder) ? Recovery.Answer.HUSH : Recovery.Answer.START;
    }

    /** Whether a play, pause or stop of the player's group is still to run, or one seen still to be judged. */
    boolean waiting(PlayerId holder) {
        return counts.pending(holder, unfinished) || plays.rooms().of(holder).speaker.doubt().isPresent();
    }

    Recovery.Answer ask(PlayerId holder, Cause cause) {
        if (waiting(holder) || justPressed(holder, cause.since().seq())) {
            return Recovery.Answer.WAIT;
        }
        if (told(holder)) {
            return Recovery.Answer.SILENCED;
        }
        // A debt ends when it is too old; a load not yet heard is over too once it has been seen.
        boolean done = cause.unheard() ? over(holder, cause) : expired(holder, cause);
        return done ? Recovery.Answer.NO : Recovery.Answer.START;
    }

    /** The last time music was asked of the player after the mark numbered {@code after}. */
    Optional<Mark> press(PlayerId holder, long after) {
        return counts.sounded(holder, after);
    }

    /** The last press of play here, if after the mark numbered {@code after}: a start seen in the app is none. */
    Optional<Intents.Intent> pressed(PlayerId holder, long after) {
        return counts.intent(holder).map(Intents.Held::play)
            .filter(play -> play != null && !play.app() && play.at().seq() > after
                && play.leader().equals(holder));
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
     * recovery of its own), asks for that music anew: it is owed from then, its age with it.
     */
    private Cause from(PlayerId holder, Cause cause) {
        return press(holder, cause.since().seq())
            .map(press -> new Cause(press, cause.unheard(), press.at()))
            .orElse(cause);
    }

    /** Whether the last intent for the player is silence, and not one a recovery may undo. */
    boolean told(PlayerId holder) {
        return counts.intent(holder)
            .filter(held -> held.last().wants() == Intents.Wants.SILENCE && !mayUndo(held)).isPresent();
    }

    /**
     * Whether the silence asked of the player is one that reached it, which ends what it was owed. One that did not
     * only holds it back, until music is asked again.
     */
    boolean ended(PlayerId holder) {
        return told(holder) && counts.ended(holder);
    }

    /**
     * Whether the last intent is a stop seen in the app that may be undone: within 30 s of a play pressed here whose
     * music was never seen playing, and the play has had no other stop undone.
     */
    private boolean mayUndo(Intents.Held held) {
        Intents.Intent stop = held.last();
        return stop.wants() == Intents.Wants.SILENCE && stop.app() && !held.seen() && held.play() != null
            && stop.at().at() - held.play().at().at() <= Ticker.nanos(START_WITHIN)
            && plays.rooms().mayUndo(held.play().at().seq(), stop.at().seq());
    }

    /** Whether nothing is left of a load not yet heard: paid, too old, or told to be silent. */
    boolean over(PlayerId holder, Cause cause) {
        Cause now = from(holder, cause);
        return plays.rooms().of(holder).speaker.seenSince(now.since()) || expired(holder, cause) || ended(holder);
    }

    /** Whether a load or a debt is too old to start anything. */
    boolean expired(PlayerId holder, Cause cause) {
        return ticker.getAsLong() - from(holder, cause).made() >= Ticker.nanos(OWED_FOR);
    }
}
