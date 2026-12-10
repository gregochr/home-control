package org.gregochr.home.archfixtures.service.api;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.state.StateStore;

/** An endpoint, which may read the store and enqueue, but may not report. */
public final class Endpoint {

    /** Allowed in {@code api}. */
    public CommandQueues queues;

    /** Allowed in {@code api}. */
    public StateStore store;
}
