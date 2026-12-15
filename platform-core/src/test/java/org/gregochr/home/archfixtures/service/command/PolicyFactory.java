package org.gregochr.home.archfixtures.service.command;

import org.gregochr.home.platform.core.command.RampPacer;
import org.gregochr.home.platform.core.command.RampWatch;

/** A class outside config that supplies the pacer and the watch. */
public final class PolicyFactory {

    /**
     * The forbidden supplier of a pacer.
     *
     * @return nothing
     */
    public RampPacer pacer() {
        return null;
    }

    /**
     * The forbidden supplier of a watch.
     *
     * @return nothing
     */
    public RampWatch watch() {
        return null;
    }
}
