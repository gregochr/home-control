package org.gregochr.home.archfixture;

import org.gregochr.home.platform.core.command.CommandQueues;

/** A class that breaks the CommandQueues rule, for the tests that show the rule catches it. */
public final class QueuesHolder {

    /** The forbidden dependency. */
    public CommandQueues queues;
}
