package org.gregochr.home.archfixtures.service;

import org.gregochr.home.platform.core.command.CommandQueues;

/** A class of the service's root package that breaks the CommandQueues rule. */
public final class QueuesHolder {

    /** The forbidden dependency. */
    public CommandQueues queues;
}
