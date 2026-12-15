package org.gregochr.home.archfixtures.service.config;

import org.gregochr.home.platform.core.command.RampPacer;
import org.gregochr.home.platform.core.command.RampWatch;

/** A class of the config package that supplies the pacer and the watch, which is allowed. */
public final class PolicyWiring {

    /**
     * The allowed supplier of a pacer.
     *
     * @return nothing
     */
    public RampPacer pacer() {
        return null;
    }

    /**
     * The allowed supplier of a watch.
     *
     * @return nothing
     */
    public RampWatch watch() {
        return null;
    }
}
