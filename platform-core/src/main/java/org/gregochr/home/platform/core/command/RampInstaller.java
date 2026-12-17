package org.gregochr.home.platform.core.command;

import java.util.HashMap;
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
        if (start.limit() != null && !links.ramps().admit(id, start.limit().max(), start.overlaps())) {
            settler.settle(command, new Outcome.Failed(start.limit().problem()), finished.startedAt());
            return current;
        }
        if (current != null) {
            lane.replace(command.id(), current);
        }
        ActiveRamp next = new ActiveRamp(command, id, finished.startedAt(), finished.startedTick(), start);
        joinMembers(next, start, command);
        lane.defer(() -> links.ramps().track(id, command.id()));
        start.overlaps().forEach(overlap -> lane.defer(() -> replaceOverlap(overlap, command)));
        return next;
    }

    /**
     * Cancels an overlapping ramp for the newcomer, which runs once the lock is gone. The refusal read the overlap's
     * published view, and a ramp can commit between that read and this cancel, which a committed ramp refuses. So the
     * overlap is read again after the cancel: one that is still installed, older and committed was not replaced, and
     * the newcomer, which the limit and the lights counted it out for, fails as a ramp on a queue whose own ramp is
     * committed does, with {@link Problems#rampEnding()}.
     */
    private void replaceOverlap(ResourceId overlap, QueuedCommand command) {
        links.ledger().cancelRamp(overlap, CancelReason.REPLACED, command.id(), OptionalLong.of(command.sequence()));
        boolean stillCommitted = links.ramps().view(overlap)
            .filter(other -> other.phase() == RampView.Phase.PAUSING && other.sequence() < command.sequence())
            .isPresent();
        if (stillCommitted) {
            links.ramps().giveWay(id, command.id());
        }
    }

    /**
     * Brings the members' bases up to what they had applied when the starter read their levels, and marks the nudges
     * still queued or running on them, whose rebase is on its way (STEP-9 2.4, R4).
     */
    private void joinMembers(ActiveRamp next, RampStart start, QueuedCommand command) {
        long now = deps.ticker().getAsLong();
        CommandFamily family = command.spec().family().orElseThrow();
        Map<CommandId, ResourceId> marked = new LinkedHashMap<>();
        // What the ramp has seen of each member: what the starter recorded, or else everything up to the ramp command.
        Map<ResourceId, Long> floors = new HashMap<>();
        for (ResourceId member : start.members()) {
            floors.put(member, start.memberSequences().getOrDefault(member, command.sequence()));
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
        RampView view = next.view();
        lane.defer(() -> reconcileMarks(view, family, floors, marked));
    }

    /**
     * Runs once the ramp is published and the lock is gone, so everything is read after the ramp is visible. A nudge
     * that started on a member after the install read it is found and marked (a worker that took it earlier saw no
     * ramp to mark). A marked nudge that is no longer queued or running on its member settled before the ramp was
     * visible, or is settling now: it gets the same follow-up its own settle does, which rebases the ramp to what
     * it applied or gives the mark back. Both are gated by the mark, so whichever comes first acts and the other does
     * nothing. A nudge still there settles after the ramp is visible, and its own follow-up finds the mark.
     */
    private void reconcileMarks(RampView view, CommandFamily family, Map<ResourceId, Long> sequences,
            Map<CommandId, ResourceId> marked) {
        try {
            for (ResourceId member : sequences.keySet()) {
                links.ramps().pendingOn(member).stream()
                    .filter(nudge -> !marked.containsKey(nudge.id())
                        && nudge.spec().onRamp(family) instanceof RampEffect.Rebase)
                    .forEach(nudge -> {
                        links.ramps().markIfPending(view, member, nudge.id());
                        marked.put(nudge.id(), member);
                    });
            }
            sequences.forEach((member, seen) -> links.ramps().settledRebasesOn(member, seen, family).stream()
                .filter(nudge -> !marked.containsKey(nudge)).forEach(nudge -> {
                    links.ledger().markRebase(view.resource(), view.id(), member, nudge);
                    marked.put(nudge, member);
                }));
            marked.forEach((nudge, member) -> {
                if (links.ramps().pendingOn(member).stream().noneMatch(pending -> pending.id().equals(nudge))) {
                    links.ramps().followUp(view, member, nudge);
                }
            });
        } catch (RuntimeException e) {
            LOG.error("The marks of ramp {} could not be reconciled", view.id(), e);
        }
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
        List<RampView> overlapping = start.overlaps().stream()
            .flatMap(overlap -> links.ramps().view(overlap).stream()).toList();
        Optional<Outcome> newer = overlapping.stream().filter(other -> other.sequence() > command.sequence())
            .findFirst().map(other -> new Outcome.Cancelled(CancelReason.REPLACED, other.id()));
        if (newer.isPresent()) {
            return newer;
        }
        // An older overlap that is past its commit point cannot be cancelled, so it is not replaced: the newcomer
        // fails, as it does on a queue whose own ramp is past it. Only the ramps a cancel can end are replaceable.
        return overlapping.stream().anyMatch(other -> other.phase() == RampView.Phase.PAUSING)
            ? Optional.of(new Outcome.Failed(Problems.rampEnding())) : Optional.empty();
    }
}
