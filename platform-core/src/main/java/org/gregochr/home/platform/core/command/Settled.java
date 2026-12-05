package org.gregochr.home.platform.core.command;

/**
 * An outcome the planner decided for a command, to be recorded and emitted by the queue.
 *
 * @param command the command that ended
 * @param outcome how it ended
 */
record Settled(QueuedCommand command, Outcome outcome) {
}
