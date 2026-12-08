package org.gregochr.home.platform.core.command;

import java.util.List;

/**
 * What a lock-free reader may see of a queue: the running command and the queued ones, as one consistent pair that
 * is replaced as a whole at the end of every critical section, never changed in place.
 *
 * @param running the running command, or null
 * @param queued the queued commands, oldest first
 */
record QueueView(RunningCommand running, List<QueuedCommand> queued) {

    /** A queue with nothing in it. */
    static final QueueView EMPTY = new QueueView(null, List.of());
}
