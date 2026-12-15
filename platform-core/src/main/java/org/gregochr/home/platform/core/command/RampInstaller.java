package org.gregochr.home.platform.core.command;

import java.util.Optional;
import java.util.OptionalLong;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.CancelReason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Installs the ramp a ramp command has begun, in the same critical section that frees the worker (STEP-9 2.3), or
 * turns it away. Every method runs under the queue's lock.
 */
final class RampInstaller {

    private static final Logger LOG = LoggerFactory.getLogger(RampInstaller.class);

    private final QueueDependencies deps;
    private final ResourceId id;
    private final QueueLinks links;
    private final RampPending pending;
    private final Settler settler;
    private final RampLane lane;

    RampInstaller(QueueDependencies deps, ResourceId id, QueueLinks links, RampPending pending, Settler settler,
            RampLane lane) {
        this.deps = deps;
        this.id = id;
        this.links = links;
        this.pending = pending;
        this.settler = settler;
        this.lane = lane;
    }

    /** Whether a result is the start of a ramp, which is installed and never settled as an outcome. */
    static boolean starts(Outcome.Executed result) {
        return result instanceof Outcome.Ongoing;
    }

    /**
     * Installs the ramp the finished command began, replacing the ramp that is installed, or settles the command
     * without installing it.
     *
     * @param finished the ramp command, whose starter returned {@link Outcome.Ongoing}
     * @param result the starter's result
     * @param current the ramp installed now, or null
     * @return the ramp installed after this, which is {@code current} if the command was turned away
     */
    ActiveRamp install(RunningCommand finished, Outcome.Executed result, ActiveRamp current) {
        RampStart start = ((Outcome.Ongoing) result).start();
        QueuedCommand command = finished.command();
        Optional<RampPending.Entry> entry = pending.remove(command);
        Optional<Outcome> refusal = refusal(entry, start, command);
        if (refusal.isPresent()) {
            settler.settle(command, refusal.get(), finished.startedAt());
            return current;
        }
        if (current != null) {
            lane.end(CancelReason.REPLACED, command.id(), current);
        }
        ActiveRamp next = new ActiveRamp(command, id, finished.startedAt(), finished.startedTick(), start);
        entry.flatMap(RampPending.Entry::rebase).ifPresent(units -> next.rebase(units, deps.ticker().getAsLong()));
        lane.defer(() -> links.ramps().track(id, command.id()));
        start.overlaps().forEach(overlap -> lane.defer(() ->
            links.ledger().cancelRamp(overlap, CancelReason.REPLACED, command.id(),
                OptionalLong.of(command.sequence()))));
        return next;
    }

    private Optional<Outcome> refusal(Optional<RampPending.Entry> entry, RampStart start, QueuedCommand command) {
        if (!links.ramps().attached()) {
            LOG.error("Command {} started a ramp, but this service has no ramp runner", command.id());
            return Optional.of(Outcomes.failedInternally());
        }
        if (links.ramps().stopped()) {
            return Optional.of(Outcomes.abandoned());
        }
        if (entry.filter(RampPending.Entry::cancelled).isPresent()) {
            return Optional.of(entry.get().outcome());
        }
        return start.overlaps().stream().flatMap(overlap -> links.ramps().view(overlap).stream())
            .filter(other -> other.sequence() > command.sequence()).findFirst()
            .map(newer -> new Outcome.Cancelled(CancelReason.REPLACED, newer.id()));
    }
}
