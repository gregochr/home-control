package org.gregochr.home.platform.core.command;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
     * without installing it. A ramp that is past its commit point is not replaced: the newcomer fails. A ramp command
     * that was cancelled while it waited never gets here ({@link RampLane#finished} settles it with its mark).
     *
     * @param finished the ramp command, whose starter returned {@link Outcome.Ongoing}
     * @param result the starter's result
     * @param current the ramp installed now, or null
     * @return the ramp installed after this, which is {@code current} if the command was turned away
     */
    ActiveRamp install(RunningCommand finished, Outcome.Executed result, ActiveRamp current) {
        RampStart start = ((Outcome.Ongoing) result).start();
        QueuedCommand command = finished.command();
        pending.remove(command);
        Optional<Outcome> refusal = refusal(start, command, current);
        if (refusal.isPresent()) {
            settler.settle(command, refusal.get(), finished.startedAt());
            return current;
        }
        if (current != null) {
            lane.end(CancelReason.REPLACED, command.id(), current);
        }
        ActiveRamp next = new ActiveRamp(command, id, finished.startedAt(), finished.startedTick(), start);
        joinMembers(next, start, command);
        lane.defer(() -> links.ramps().track(id, command.id()));
        start.overlaps().forEach(overlap -> lane.defer(() ->
            links.ledger().cancelRamp(overlap, CancelReason.REPLACED, command.id(),
                OptionalLong.of(command.sequence()))));
        return next;
    }

    /**
     * Brings the members' bases up to what they had applied when the starter read their levels, and marks the nudges
     * still queued or running on them, whose rebase is on its way (STEP-9 2.4, R4).
     */
    private void joinMembers(ActiveRamp next, RampStart start, QueuedCommand command) {
        long now = deps.ticker().getAsLong();
        CommandFamily family = command.spec().family().orElseThrow();
        Map<CommandId, ResourceId> marked = new LinkedHashMap<>();
        for (ResourceId member : start.members()) {
            // The nudges still to land are read first, so one that lands after is never missed: it is in this list.
            List<QueuedCommand> pending = links.ramps().pendingOn(member);
            Long seen = start.memberSequences().get(member);
            if (seen != null) {
                next.raiseBase(member, seen);
            }
            pending.stream().filter(nudge -> nudge.spec().onRamp(family) instanceof RampEffect.Rebase)
                .forEach(nudge -> {
                    next.mark(nudge.id(), member, now);
                    marked.put(nudge.id(), member);
                });
        }
        if (!marked.isEmpty()) {
            lane.defer(() -> giveBackSettledMarks(marked));
        }
    }

    /**
     * Runs once the ramp is published and the lock is gone. A nudge that settled after its member was read, but before
     * the ramp was visible, found no ramp to follow up, so its mark would be nobody's to clear: a nudge no longer
     * queued or running on its member gives its mark back here. One still there settles after the ramp is visible,
     * and follows up then (its follow-up reads the holders after its own queue has published, so one of the two
     * always sees the other).
     */
    private void giveBackSettledMarks(Map<CommandId, ResourceId> marked) {
        marked.forEach((nudge, member) -> {
            if (links.ramps().pendingOn(member).stream().noneMatch(pending -> pending.id().equals(nudge))) {
                links.ledger().clearRebase(id, nudge);
            }
        });
    }

    private Optional<Outcome> refusal(RampStart start, QueuedCommand command, ActiveRamp current) {
        if (!links.ramps().attached()) {
            LOG.error("Command {} started a ramp, but this service has no ramp runner", command.id());
            return Optional.of(Outcomes.failedInternally());
        }
        if (links.ramps().stopped()) {
            return Optional.of(Outcomes.abandoned());
        }
        if (current != null && current.ending()) {
            return Optional.of(new Outcome.Failed(Problems.rampEnding()));
        }
        return start.overlaps().stream().flatMap(overlap -> links.ramps().view(overlap).stream())
            .filter(other -> other.sequence() > command.sequence()).findFirst()
            .map(newer -> new Outcome.Cancelled(CancelReason.REPLACED, newer.id()));
    }
}
