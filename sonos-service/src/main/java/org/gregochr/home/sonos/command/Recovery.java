package org.gregochr.home.sonos.command;

import java.util.function.BooleanSupplier;

/**
 * Asked by a reload that gives a room its music again, under the coordinator's lock, after every wait and right before
 * each send, whether that may still be done ({@link RecoveryGate}). It waits for no device and no queue's turn; asking
 * whether a command is still to run does take the command queues' monitor for the look-up.
 */
@FunctionalInterface
public interface Recovery {

    /** What may be done now. */
    enum Answer {
        /** Load it, and start it. */
        START,
        /** Load it, but leave a stopped room stopped. */
        QUIET,
        /** Load it and never start it: silence was asked of the room, or seen on it. */
        HUSH,
        /** Send nothing. */
        NO,
        /** Send nothing, because of a silence: a load that must go anyway is a {@link #HUSH} one. */
        SILENCED,
        /** A play or pause is still to run: send nothing now, and ask again later. */
        WAIT;

        /** Whether nothing is to be sent. */
        boolean refused() {
            return this == NO || this == SILENCED;
        }
    }

    /**
     * Says what may be done now.
     *
     * @return the answer
     */
    Answer ask();

    /** This recovery, for a room that is still to be given its address when it may no longer be started. */
    default Recovery orQuietly() {
        Recovery all = this;
        return new Recovery() {
            @Override
            public Recovery.Answer ask() {
                Recovery.Answer may = all.ask();
                return switch (may) {
                    case NO -> Recovery.Answer.QUIET;
                    case SILENCED -> Recovery.Answer.HUSH;
                    default -> may;
                };
            }

            @Override
            public void starting() {
                all.starting();
            }
        };
    }

    /** A load that starts the room is about to be sent. */
    default void starting() {
        // Only a load not yet heard remembers it.
    }

    /** This recovery, but one refused for silence loads without playing where {@code where} says so when asked. */
    default Recovery quietlyWhere(BooleanSupplier where) {
        Recovery all = this;
        return new Recovery() {
            @Override
            public Recovery.Answer ask() {
                Recovery.Answer may = all.ask();
                return may == Recovery.Answer.SILENCED && where.getAsBoolean() ? Recovery.Answer.HUSH : may;
            }

            @Override
            public void starting() {
                all.starting();
            }
        };
    }
}
