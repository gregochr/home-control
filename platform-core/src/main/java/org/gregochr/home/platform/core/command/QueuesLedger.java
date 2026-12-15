package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.CancelReason;

/**
 * The {@link CommandLedger} over one service's {@link CommandQueues}. It is an adapter and not an implementation on
 * {@code CommandQueues} itself, so the queues' public surface (which callers inject) does not grow and an injection
 * by type cannot find two.
 */
final class QueuesLedger implements CommandLedger {

    private final CommandQueues queues;

    QueuesLedger(CommandQueues queues) {
        this.queues = Objects.requireNonNull(queues, "queues");
    }

    @Override
    public void recordApplied(ResourceId resource, CommandFamily family, CommandId by) {
        queues.recordApplied(resource, family, by);
    }

    @Override
    public boolean newerApplied(ResourceId resource, CommandFamily family, CommandId command) {
        return queues.newerApplied(resource, family, command);
    }

    @Override
    public void clearSettling(ResourceId resource) {
        queues.clearSettling(resource);
    }

    @Override
    public void clearSettling(ResourceId resource, Set<CommandFamily> families) {
        queues.clearSettling(resource, families);
    }

    @Override
    public Sweep supersedeQueued(ResourceId resource, CommandFamily family, CommandId into) {
        return queues.supersedeQueued(resource, family, into);
    }

    @Override
    public Optional<CommandId> runningBefore(ResourceId resource, CommandFamily family, CommandId into) {
        return queues.runningBefore(resource, family, into);
    }

    @Override
    public CompletableFuture<Void> cancelRamp(ResourceId resource, CancelReason reason, CommandId by,
            OptionalLong olderThan) {
        OptionalLong limit = olderThan.isPresent() || by == null ? olderThan
            : queues.sequenceOf(by).map(OptionalLong::of).orElse(OptionalLong.empty());
        return new RampOps(queues.requireQueue(resource)).cancel(reason, by, limit, limit);
    }

    @Override
    public CompletableFuture<Void> cancelInstalledRamp(ResourceId resource, CommandId rampId, CancelReason reason) {
        return new RampOps(queues.requireQueue(resource)).cancelInstalled(rampId, reason);
    }

    @Override
    public void markRebase(ResourceId rampResource, CommandId rampId, ResourceId member, CommandId nudge) {
        new RampOps(queues.requireQueue(rampResource)).markRebase(rampId, member, nudge);
    }

    @Override
    public long appliedSequence(ResourceId resource) {
        return queues.requireQueue(resource).appliedSequence();
    }

    @Override
    public void rebaseRamp(ResourceId rampResource, CommandId rampId, ResourceId member, int units,
            CommandId nudge) {
        OptionalLong sequence = nudge == null ? OptionalLong.empty()
            : queues.sequenceOf(nudge).map(OptionalLong::of).orElse(OptionalLong.empty());
        OptionalLong stamp = nudge == null ? OptionalLong.empty()
            : queues.rampLink().settledNudge(nudge).map(settled -> OptionalLong.of(settled.stamp()))
                .orElse(OptionalLong.empty());
        new RampOps(queues.requireQueue(rampResource)).rebase(rampId, member, units, nudge, sequence, stamp);
    }

    @Override
    public void clearRebase(ResourceId rampResource, CommandId rampId, CommandId nudge) {
        new RampOps(queues.requireQueue(rampResource)).clearRebase(rampId, nudge);
    }

    @Override
    public Optional<RampView> ramp(ResourceId resource) {
        return queues.requireQueue(resource).ramp();
    }

    @Override
    public boolean commitPausing(ResourceId resource, CommandId rampId) {
        return new RampOps(queues.requireQueue(resource)).commitPausing(rampId);
    }

    @Override
    public CompletableFuture<CommandStatus> await(CommandId id, Duration patience) {
        return queues.outcomes().await(id, patience);
    }
}
