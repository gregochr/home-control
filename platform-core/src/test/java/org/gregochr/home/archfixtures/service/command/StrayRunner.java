package org.gregochr.home.archfixtures.service.command;

import org.gregochr.home.platform.core.command.CommandQueues;

/** Another class of the command package, which may not use the queues. */
public final class StrayRunner {

    /** The forbidden dependency. */
    public CommandQueues queues;
}
