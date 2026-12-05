package org.gregochr.home.platform.core.command;

import java.util.Objects;

/**
 * What two adjacent queued commands become when one is added next to the other.
 */
public sealed interface Combination {

    /**
     * The two commands become one, which keeps the later command's ID.
     *
     * @param spec the merged command
     */
    record Merged(CommandSpec spec) implements Combination {

        /**
         * Checks the merged spec.
         *
         * @throws NullPointerException if the spec is null
         */
        public Merged {
            Objects.requireNonNull(spec, "merged spec");
        }
    }

    /**
     * The two commands have exactly no net effect, so neither runs. Only for exact involutions.
     */
    record CancelOut() implements Combination {
    }
}
