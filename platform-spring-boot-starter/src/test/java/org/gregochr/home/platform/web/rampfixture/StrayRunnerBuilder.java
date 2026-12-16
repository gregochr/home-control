package org.gregochr.home.platform.web.rampfixture;

import org.gregochr.home.platform.core.command.RampRunner;

/** A class that breaks the starter's ramp rule by building a runner of its own; it is imported, never run. */
public final class StrayRunnerBuilder {

    private StrayRunnerBuilder() {
    }

    /**
     * Builds a runner, which the rule forbids.
     *
     * @return the runner
     */
    public static RampRunner build() {
        return new RampRunner(null, null, null, null);
    }
}
