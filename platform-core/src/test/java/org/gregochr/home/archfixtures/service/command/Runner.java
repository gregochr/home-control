package org.gregochr.home.archfixtures.service.command;

import org.gregochr.home.platform.core.command.CommandQueues;

/** A command runner, which may use the queues but not the store. */
public final class Runner {

    /** Allowed in {@code command}. */
    public CommandQueues queues;
}
