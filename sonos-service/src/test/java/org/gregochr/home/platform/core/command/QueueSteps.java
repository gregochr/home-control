package org.gregochr.home.platform.core.command;

import org.gregochr.home.platform.core.ResourceId;

/** Runs one queued command on the calling thread, for a simulation that starts no workers. */
public final class QueueSteps {

    private QueueSteps() {
    }

    /** Runs the next command of a resource, if it has one that may run; true if it did something. */
    public static boolean runNext(CommandQueues queues, ResourceId resource) {
        return queues.queueFor(resource).map(ResourceQueue::runNext).orElse(false);
    }
}
