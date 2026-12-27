package org.gregochr.home.platform.core.command;

import java.time.Instant;

import org.gregochr.home.platform.core.ResourceId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gives a command its one final outcome and emits its {@code command} event. The first settle of a command wins,
 * decided by the command's own {@link QueuedCommand.Settlement} marker, which no eviction or expiry of the bounded
 * outcome history can reset; any later one (the shutdown fallback and a lock holder that was stalled in a hook,
 * both settling the same command) does nothing, so a real result is never overwritten by an abandoned one and no
 * event is sent twice.
 *
 * <p>A command that fails is logged once at INFO, by the settle that wins, so a failure is in the log with the
 * client that caused it. Only {@link Outcome.Failed} counts as a failure: a success, a supersession or merge (normal
 * flow), a drop as stale and an abandonment on shutdown are not logged here. The line carries the command's name,
 * the resource path, the problem type URI and the client, and never the problem's detail or any command value.
 */
final class Settler {

    private static final Logger LOG = LoggerFactory.getLogger(Settler.class);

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
        try {
            outcomes.record(command, outcome, startedAt, finishedAt);
        } finally {
            command.settlement().over();
        }
        if (outcome instanceof Outcome.Failed failed) {
            LOG.info("Command {} on {} failed with {} (client {})", command.spec().name(), resource.path(),
                failed.problem().typeUri(), command.clientId());
        }
        deps.store().publishCommand(resource, outcome.event(command.id(), command.spec().name())
            .withCaller(command.clientId(), command.enqueuedAt(), startedAt, finishedAt));
    }

    /**
     * Settles what a queue whose lock is stuck last published (queued: dropped, running: abandoned) and clears its
     * pending id and desired from the resource's state, none of which needs the queue lock.
     */
    void settleAll(QueueView stuck) {
        stuck.queued().forEach(command ->
            settleOrLog(command, markOr(stuck, command, Outcomes.droppedStale()), null));
        RunningCommand current = stuck.running();
        if (current != null && current.command().spec() instanceof RampPoint point) {
            // The point never reports, and no ramp is left to hold it back: fenced, it sends nothing when it wakes.
            point.fence();
        }
        if (current != null && !current.internal()) {
            settleOrLog(current.command(), markOr(stuck, current.command(), Outcomes.abandoned()),
                current.startedAt());
        }
        RampView ramp = stuck.ramp();
        if (ramp != null) {
            settleOrLog(ramp.command(), Outcomes.abandoned(), ramp.startedAt());
        }
        deps.store().update(resource,
            state -> state.withPendingCommandId(null).withDesired(null).withRamp(null));
    }

    /** One command that cannot be recorded must not leave the others of a dropped queue without an outcome. */
    private void settleOrLog(QueuedCommand command, Outcome outcome, Instant startedAt) {
        try {
            settle(command, outcome, startedAt);
        } catch (RuntimeException e) {
            LOG.error("Command {} on {} could not be settled", command.id(), resource.path(), e);
        }
    }

    /** A ramp command that was cancelled while it waited ends as the cancel says, whatever shutdown would have said. */
    private static Outcome markOr(QueueView stuck, QueuedCommand command, Outcome otherwise) {
        Outcome.Cancelled mark = stuck.cancelled().get(command.id());
        return mark != null ? mark : otherwise;
    }
}
