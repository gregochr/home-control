package org.gregochr.home.platform.core.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.ResourceId;

/**
 * Decides what happens to a resource's queue when a command arrives. It is pure: it changes nothing and records
 * nothing, so the queue commits a plan, or a 429, with nothing to undo (docs/STEP-2.md "The enqueue planner").
 *
 * <p>The planner runs under the queue lock and calls only the spec's pure hooks. A merged spec must keep the
 * invariants of {@link CommandInvariants}; if it does not, planning fails with {@link IllegalStateException} before
 * anything has changed.
 */
final class QueuePlanner {

    /** The most commands that may wait in one queue, not counting the running one. */
    static final int MAX_QUEUED = 16;

    private QueuePlanner() {
    }

    /**
     * Plans the arrival of a command.
     *
     * @param queued the queued commands, oldest first (the running command is not among them)
     * @param incoming the new command
     * @return the new queue and the outcomes to record, or {@link PlanResult.Full}
     */
    static PlanResult plan(List<QueuedCommand> queued, QueuedCommand incoming) {
        List<QueuedCommand> list = new ArrayList<>(queued);
        List<Settled> settled = new ArrayList<>();
        QueuedCommand arriving = incoming;
        Optional<Combination> combination = list.isEmpty()
            ? Optional.empty()
            : incoming.spec().combineWith(list.getLast().spec());
        if (combination.isPresent()) {
            QueuedCommand last = list.removeLast();
            if (!(combination.get() instanceof Combination.Merged merged)) {
                settled.add(new Settled(last, new Outcome.Succeeded(true, null)));
                settled.add(new Settled(incoming, new Outcome.Succeeded(true, null)));
                return new PlanResult.Plan(list, settled);
            }
            CommandInvariants.check(merged.spec());
            settled.add(new Settled(last, new Outcome.Merged(incoming.id())));
            arriving = new QueuedCommand(merged.spec(), incoming.id(), incoming.resource(), last.enqueuedAt(),
                incoming.clientId(), incoming.sequence(), last.enqueuedTick(), incoming.settlement());
        }
        supersede(list, arriving, settled);
        list.add(arriving);
        if (list.size() > MAX_QUEUED) {
            return new PlanResult.Full();
        }
        return new PlanResult.Plan(list, settled);
    }

    private static void supersede(List<QueuedCommand> list, QueuedCommand arriving, List<Settled> settled) {
        CommandSpec spec = arriving.spec();
        Optional<CommandFamily> family = spec.family();
        if (family.isEmpty() || spec.dependsOn().contains(family.get())) {
            return;
        }
        for (int i = list.size() - 1; i >= 0; i--) {
            CommandSpec earlier = list.get(i).spec();
            if (family.equals(earlier.family()) && spec.covers(earlier)) {
                settled.add(new Settled(list.remove(i), new Outcome.Superseded(arriving.id())));
            } else if (earlier.dependsOn().contains(family.get())) {
                return;
            }
        }
    }

    /**
     * Plans a command into a resource's queue, or refuses it. The events its planning settles other commands with
     * are built here, so that one that cannot be built fails before the queue is touched.
     */
    static PlanResult.Plan admit(List<QueuedCommand> queued, QueuedCommand incoming, ResourceId resource) {
        if (!(plan(queued, incoming) instanceof PlanResult.Plan plan)) {
            throw Problems.queueFull(resource);
        }
        plan.settled().forEach(settled ->
            settled.outcome().event(settled.command().id(), settled.command().spec().name()));
        return plan;
    }
}
