package org.gregochr.home.platform.core.command;

import java.util.List;

/**
 * What the planner decided for one enqueue: a new queue and the outcomes to record, or a refusal.
 */
sealed interface PlanResult {

    /**
     * The command is accepted.
     *
     * @param queue the new list of queued commands, oldest first
     * @param settled the outcomes to record for commands that merged, were superseded or cancelled out
     */
    record Plan(List<QueuedCommand> queue, List<Settled> settled) implements PlanResult {
    }

    /** The queue is full: 429, with no outcomes and no events. */
    record Full() implements PlanResult {
    }
}
