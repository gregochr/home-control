package org.gregochr.home.sonos.command;

import java.time.Duration;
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
     * @param quick whether the load was never seen to play, so that a stop reported soon after it is undone once
     * @param made when the debt was made, or the load sent
     */
    record Cause(Mark since, boolean unheard, boolean quick, long made) {

        /** A load that has not been heard. */
        static Cause load(Mark sent) {
            return new Cause(sent, true, true, sent.at());
        }
    }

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
                if (cause.quick()) {
                    plays.rooms().of(holder).starting(cause.since());
                }
            }
        };
    }

    /** For a room an earlier run left on the relay: any play, pause or stop since the start stops it being started. */
    Recovery leftOver(PlayerId holder) {
        return () -> {
            if (waiting(holder)) {
                return Recovery.Answer.WAIT;
            }
            return counts.acted(holder).isPresent() ? Recovery.Answer.QUIET : Recovery.Answer.START;
        };
    }

    /** Whether a play, pause or stop of the player's group is still to run. */
    boolean waiting(PlayerId holder) {
        return counts.pending(holder, unfinished);
    }

    Recovery.Answer ask(PlayerId holder, Cause cause) {
        if (waiting(holder)) {
            return Recovery.Answer.WAIT;
        }
        boolean refused = told(holder, cause) || cause.unheard() && over(plays.rooms().of(holder), cause);
        return refused ? Recovery.Answer.NO : Recovery.Answer.START;
    }

    /** Whether a play, pause or stop has run for the player since. */
    boolean told(PlayerId holder, Cause cause) {
        return counts.acted(holder).filter(last -> last.seq() > cause.since().seq()
            || !cause.unheard() && last.at() - cause.since().at() > 0).isPresent();
    }

    /** Whether nothing is left of a load not yet heard: paid, too old, or stopped as only a person would. */
    boolean over(RelayRoom room, Cause cause) {
        return room.seenSince(cause.since()) || expired(cause)
            || cause.quick() && stopRefuses(room, cause.since());
    }

    /** Whether a load or a debt is too old to start anything. */
    boolean expired(Cause cause) {
        return ticker.getAsLong() - cause.made() >= Ticker.nanos(OWED_FOR);
    }

    /** Whether the room's first reported stop after the load rules out starting it: too late, or once already. */
    private boolean stopRefuses(RelayRoom room, Mark load) {
        return room.stoppedSince(load).filter(stop -> stop.at() - load.at() > Ticker.nanos(START_WITHIN)
            || room.startedOtherThan(load)).isPresent();
    }
}
