package org.gregochr.home.platform.core.command;

import java.util.Objects;

import org.gregochr.home.platform.core.state.CancelReason;

/**
 * What a {@link RampWatch} makes of a report.
 */
public sealed interface WatchResult {

    /** Nothing to do. */
    WatchResult NONE = new None();

    /** A report that shows the device in the state the ramp is driving it to, so the watch may judge later reports. */
    WatchResult OBSERVED = new Observed();

    /** The type of {@link #NONE}. */
    record None() implements WatchResult {
    }

    /** The type of {@link #OBSERVED}. */
    record Observed() implements WatchResult {
    }

    /**
     * The device was changed from outside: end the ramp.
     *
     * @param reason why
     */
    record Cancel(CancelReason reason) implements WatchResult {

        /**
         * Checks the reason.
         *
         * @throws NullPointerException if it is null
         */
        public Cancel {
            Objects.requireNonNull(reason, "reason");
        }
    }

    /**
     * The device was changed from outside: carry on from the new level.
     *
     * @param units the new level, in the ramp's units
     */
    record Rebase(int units) implements WatchResult {
    }
}
