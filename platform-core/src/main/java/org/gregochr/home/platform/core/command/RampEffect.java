package org.gregochr.home.platform.core.command;

import java.util.Objects;
import java.util.Optional;
import java.util.function.ToIntFunction;

import org.gregochr.home.platform.core.state.CancelReason;

/**
 * What a command does to the ramp on its resource, as {@link CommandSpec#onRamp} answers it (STEP-9 2.3). It is a pure
 * answer: the queue acts on it, under its lock, when the command is accepted or finishes.
 */
public sealed interface RampEffect {

    /**
     * Tells whether a command ends a ramp of a family when it is accepted, and why.
     *
     * @param ramping the family the ramp writes
     * @param command the command accepted
     * @return the reason the ramp ends, or empty if the command leaves it alone or only nudges it
     */
    static Optional<CancelReason> overriding(CommandFamily ramping, CommandSpec command) {
        return command.onRamp(ramping) instanceof Cancel cancel ? Optional.of(cancel.reason()) : Optional.empty();
    }

    /** The command leaves the ramp alone. */
    RampEffect NONE = new None();

    /** The type of {@link #NONE}. */
    record None() implements RampEffect {
    }

    /**
     * The command ends the ramp at once, when it is accepted.
     *
     * @param reason why
     */
    record Cancel(CancelReason reason) implements RampEffect {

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
     * The command does not end the ramp: when it succeeds, the ramp carries on from the level it left (a volume
     * nudge). The answer says how to read that level from the command's {@code applied} value.
     *
     * @param unitsOf reads the ramp's units (the level the command left) from the {@code applied} value of its
     *     {@code Succeeded} outcome
     */
    record Rebase(ToIntFunction<Object> unitsOf) implements RampEffect {

        /**
         * Checks the reader.
         *
         * @throws NullPointerException if it is null
         */
        public Rebase {
            Objects.requireNonNull(unitsOf, "unitsOf");
        }
    }
}
