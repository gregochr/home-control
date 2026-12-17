package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.CancelReason;

/** The {@link CommandLedger} of a context made without queues: every call is a bug in the caller. */
enum Unavailable implements CommandLedger {

    INSTANCE;

    private static IllegalStateException unavailable() {
        return new IllegalStateException("This execution context was made without queues, so it has no ledger");
    }

    @Override
    public void pointAimed(ResourceId resource, CommandId rampId, double units) {
        throw unavailable();
    }

    @Override
    public void pointRefused(ResourceId resource, CommandId rampId) {
        throw unavailable();
    }

    @Override
    public void recordApplied(ResourceId resource, CommandFamily family, CommandId by) {
        throw unavailable();
    }

    @Override
    public boolean newerApplied(ResourceId resource, CommandFamily family, CommandId command) {
        throw unavailable();
    }

    @Override
    public void recordApplied(ResourceId resource, CommandFamily family, long sequence) {
        throw unavailable();
    }

    @Override
    public boolean newerApplied(ResourceId resource, CommandFamily family, long sequence) {
        throw unavailable();
    }

    @Override
    public void clearSettling(ResourceId resource) {
        throw unavailable();
    }

    @Override
    public void clearSettling(ResourceId resource, Set<CommandFamily> families) {
        throw unavailable();
    }

    @Override
    public Sweep supersedeQueued(ResourceId resource, CommandFamily family, CommandId into) {
        throw unavailable();
    }

    @Override
    public Optional<CommandId> runningBefore(ResourceId resource, CommandFamily family, CommandId into) {
        throw unavailable();
    }

    @Override
    public CompletableFuture<Void> cancelRamp(ResourceId resource, CancelReason reason, CommandId by,
            OptionalLong olderThan) {
        throw unavailable();
    }

    @Override
    public CompletableFuture<Void> cancelInstalledRamp(ResourceId resource, CommandId rampId, CancelReason reason,
            CommandId by, OptionalLong olderThan) {
        throw unavailable();
    }

    @Override
    public void markRebase(ResourceId rampResource, CommandId rampId, ResourceId member, CommandId nudge) {
        throw unavailable();
    }

    @Override
    public long appliedSequence(ResourceId resource) {
        throw unavailable();
    }

    @Override
    public void clearRebase(ResourceId rampResource, CommandId rampId, CommandId nudge) {
        throw unavailable();
    }

    @Override
    public ResourceReads reads(ResourceId resource) {
        throw unavailable();
    }

    @Override
    public OptionalLong sequenceOf(CommandId command) {
        throw unavailable();
    }

    @Override
    public Optional<RampView> ramp(ResourceId resource) {
        throw unavailable();
    }

    @Override
    public boolean commitPausing(ResourceId resource, CommandId rampId) {
        throw unavailable();
    }

    @Override
    public CompletableFuture<CommandStatus> await(CommandId id, Duration patience) {
        throw unavailable();
    }
}
