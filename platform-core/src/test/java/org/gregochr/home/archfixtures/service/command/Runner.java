package org.gregochr.home.archfixtures.service.command;

import org.gregochr.home.platform.core.command.CommandQueues;

/** The class that enqueues commands, which may use the queues but not the store. */
public final class Runner {

    /** Allowed for the one class that enqueues. */
    public CommandQueues queues;

    /** A nested class, which is not the class named. */
    public static final class Nested {

        /** The forbidden dependency. */
        public CommandQueues queues;
    }
}
