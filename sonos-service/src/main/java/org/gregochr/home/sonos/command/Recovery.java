package org.gregochr.home.sonos.command;

/**
 * Asked by a reload that gives a room its music again, under the coordinator's lock, after every wait and right before
 * each send, whether that may still be done ({@link RecoveryGate}). It blocks nothing.
 */
@FunctionalInterface
public interface Recovery {

    /** What may be done now. */
    enum Answer {
        /** Load it, and start it. */
        START,
        /** Load it, but leave a stopped room stopped. */
        QUIET,
        /** Send nothing. */
        NO,
        /** A play, pause or stop is still to run: send nothing now, and ask again later. */
        WAIT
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
                return may == Recovery.Answer.NO ? Recovery.Answer.QUIET : may;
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
}
