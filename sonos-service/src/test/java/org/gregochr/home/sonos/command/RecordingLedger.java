package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.ResourceReads;
import org.gregochr.home.platform.core.command.Sweep;
import org.gregochr.home.platform.core.state.CancelReason;

/** A ledger that passes every call to a real one and notes which of the starter's reads it was asked, in order. */
final class RecordingLedger implements CommandLedger {

    private final CommandLedger real;
    private final List<String> order;
    private boolean refuseCommit;
    private boolean grantCommit;
    private Runnable onCommit = () -> { };

    RecordingLedger(CommandLedger real, List<String> order) {
        this.real = real;
        this.order = order;
    }

    /** Makes {@code commitPausing} answer false, as it does for a ramp that was cancelled meanwhile. */
    void refuseCommit() {
        this.refuseCommit = true;
    }

    /**
     * Makes {@code commitPausing} answer true without asking the real ledger (a point run by hand is not the ramp's
     * running end, which the real commit needs), and runs {@code what} once it has answered, as the end of a wait on
     * the ramp's queue lock would be.
     */
    void grantCommitThen(Runnable what) {
        this.grantCommit = true;
        this.onCommit = what;
    }

    @Override
    public long appliedSequence(ResourceId resource) {
        order.add("appliedSequence");
        return real.appliedSequence(resource);
    }

    @Override
    public ResourceReads reads(ResourceId resource) {
        return real.reads(resource);
    }

    @Override
    public OptionalLong sequenceOf(CommandId command) {
        return real.sequenceOf(command);
    }

    @Override
    public Optional<RampView> ramp(ResourceId resource) {
        order.add("ramp");
        return real.ramp(resource);
    }

    @Override
    public void recordApplied(ResourceId resource, CommandFamily family, CommandId by) {
        real.recordApplied(resource, family, by);
    }

    @Override
    public boolean newerApplied(ResourceId resource, CommandFamily family, CommandId command) {
        return real.newerApplied(resource, family, command);
    }

    @Override
    public void recordApplied(ResourceId resource, CommandFamily family, long sequence) {
        real.recordApplied(resource, family, sequence);
    }

    @Override
    public boolean newerApplied(ResourceId resource, CommandFamily family, long sequence) {
        return real.newerApplied(resource, family, sequence);
    }

    @Override
    public void clearSettling(ResourceId resource, Set<CommandFamily> families) {
        real.clearSettling(resource, families);
    }

    @Override
    public Sweep supersedeQueued(ResourceId resource, CommandFamily family, CommandId into) {
        return real.supersedeQueued(resource, family, into);
    }

    @Override
    public Optional<CommandId> runningBefore(ResourceId resource, CommandFamily family, CommandId into) {
        return real.runningBefore(resource, family, into);
    }

    @Override
    public void clearSettling(ResourceId resource) {
        real.clearSettling(resource);
    }

    @Override
    public CompletableFuture<CommandStatus> await(CommandId id, Duration patience) {
        return real.await(id, patience);
    }

    @Override
    public CompletableFuture<Void> cancelRamp(ResourceId resource, CancelReason reason, CommandId by,
                                              OptionalLong olderThan) {
        return real.cancelRamp(resource, reason, by, olderThan);
    }

    @Override
    public CompletableFuture<Void> cancelInstalledRamp(ResourceId resource, CommandId rampId, CancelReason reason) {
        return real.cancelInstalledRamp(resource, rampId, reason);
    }

    @Override
    public CompletableFuture<Void> cancelInstalledRamp(ResourceId resource, CommandId rampId, CancelReason reason,
                                                       CommandId by) {
        return real.cancelInstalledRamp(resource, rampId, reason, by);
    }

    @Override
    public void markRebase(ResourceId rampResource, CommandId rampId, ResourceId member, CommandId nudge) {
        real.markRebase(rampResource, rampId, member, nudge);
    }

    @Override
    public void clearRebase(ResourceId rampResource, CommandId rampId, CommandId nudge) {
        real.clearRebase(rampResource, rampId, nudge);
    }

    @Override
    public boolean commitPausing(ResourceId resource, CommandId rampId) {
        boolean committed = grantCommit || !refuseCommit && real.commitPausing(resource, rampId);
        onCommit.run();
        return committed;
    }
}
