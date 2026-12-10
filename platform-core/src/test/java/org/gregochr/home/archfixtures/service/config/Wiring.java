package org.gregochr.home.archfixtures.service.config;

import org.gregochr.home.archfixtures.service.Target;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.StateStore;

/** The service's wiring, which may use all of them. */
public final class Wiring {

    /** Allowed in {@code config}. */
    public DeviceReports reports;

    /** Allowed in {@code config}. */
    public CommandQueues queues;

    /** Allowed in {@code config}. */
    public StateStore store;

    /** Allowed in {@code config}. */
    public Target target;
}
