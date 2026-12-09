package org.gregochr.home.platform.core.command;

import java.time.Instant;

import org.gregochr.home.platform.core.ResourceId;

/**
 * Gives a command its one final outcome and emits its {@code command} event. The first settle of a command wins,
 * decided by the command's own {@link QueuedCommand.Settlement} marker, which no eviction or expiry of the bounded
 * outcome history can reset; any later one (the shutdown fallback and a lock holder that was stalled in a hook,
 * both settling the same command) does nothing, so a real result is never overwritten by an abandoned one and no
 * event is sent twice.
 */
final class Settler {

    private final QueueDependencies deps;
    private final OutcomeStore outcomes;
    private final ResourceId resource;

    Settler(QueueDependencies deps, OutcomeStore outcomes, ResourceId resource) {
        this.deps = deps;
        this.outcomes = outcomes;
        this.resource = resource;
    }

    /** Records the outcome and emits the event, both carrying the caller and the same times, unless settled. */
    void settle(QueuedCommand command, Outcome outcome, Instant startedAt) {
        if (!command.settlement().claim()) {
            return;
        }
        Instant finishedAt = deps.clock().instant();
        outcomes.record(command, outcome, startedAt, finishedAt);
        deps.store().publishCommand(resource, outcome.event(command.id(), command.spec().name())
            .withCaller(command.clientId(), command.enqueuedAt(), startedAt, finishedAt));
    }

    /**
     * Settles what a queue whose lock is stuck last published (queued: dropped, running: abandoned) and clears its
     * pending id and desired from the resource's state, none of which needs the queue lock.
     */
    void settleAll(QueueView stuck) {
        stuck.queued().forEach(command -> settle(command, Outcomes.droppedStale(), null));
        RunningCommand current = stuck.running();
        if (current != null) {
            settle(current.command(), Outcomes.abandoned(), current.startedAt());
        }
        deps.store().update(resource, state -> state.withPendingCommandId(null).withDesired(null));
    }
}
