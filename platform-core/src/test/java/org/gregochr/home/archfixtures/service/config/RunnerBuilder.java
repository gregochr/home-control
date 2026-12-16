package org.gregochr.home.archfixtures.service.config;

import org.gregochr.home.platform.core.command.RampRunner;

/** A class of the config package that constructs the runner, which no service class may do. */
public final class RunnerBuilder {

    /**
     * The forbidden construction.
     *
     * @return a runner
     */
    public RampRunner build() {
        return new RampRunner(null, null, null, null);
    }
}
