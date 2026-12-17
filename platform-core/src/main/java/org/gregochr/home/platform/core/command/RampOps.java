package org.gregochr.home.platform.core.command;

import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.CancelReason;

/**
 * What the ramp's ledger and runner ask of one resource's queue (STEP-9 2.3). Each operation takes that queue's lock
 * and no other, changes the ramp lane, and publishes the result, through {@link LockedQueue#underLock}.
 */
final class RampOps {

    private final ResourceQueue queue;
    private final RampLane lane;

    RampOps(ResourceQueue queue) {
        this.queue = queue;
        this.lane = queue.lane();
    }

    /** Cancels the ramp and the pending ramp commands (see {@link RampLane#cancel}); idempotent. */
    CompletableFuture<Void> cancel(CancelReason reason, CommandId by, OptionalLong before, OptionalLong olderThan) {
        return queue.underLock(() -> lane.cancel(reason, by, before, olderThan));
    }

    /** Cancels the installed ramp if it is the one named; the lock is waited for, so never from the scheduler. */
    CompletableFuture<Void> cancelInstalled(CommandId rampId, CancelReason reason, CommandId by,
            OptionalLong olderThan) {
        return queue.underLock(() -> lane.cancelInstalled(rampId, reason, by, olderThan));
    }

    /** Fails the installed ramp if it is the one named, whatever its phase; the lock is waited for. */
    void giveWay(CommandId rampId) {
        queue.underLock(() -> {
            lane.giveWay(rampId);
            return Boolean.TRUE;
        });
    }

    /**
     * Ends the ramp the runner judged, if it is still installed, because its device is gone or offline for good. It
     * never waits for the lock, so the scheduler's thread is never blocked: a miss is tried again at the next wake.
     *
     * @return false only if the lock was busy
     */
    boolean tryEndJudged(CommandId rampId, CancelReason reason) {
        return queue.tryUnderLock(0, () -> lane.endJudged(rampId, reason)).isPresent();
    }

    /** Fails a ramp whose end has not landed within its grace, if the lock is free; false if it was busy. */
    boolean tryFailExpiredEnd(CommandId rampId, long nowTick) {
        return queue.tryUnderLock(0, () -> lane.failExpiredEnd(rampId, nowTick)).isPresent();
    }

    /** {@code DELETE}: cancels what the key names, and holds a gliding device where it is. */
    RampCommands.Cancellation delete(String rampKey) {
        return queue.underLock(() -> lane.reactions().delete(rampKey));
    }

    void markRebase(CommandId rampId, ResourceId member, CommandId nudge) {
        queue.underLock(() -> {
            lane.reactions().markRebase(rampId, member, nudge);
            return Boolean.TRUE;
        });
    }

    void rebase(CommandId rampId, ResourceId member, int units, CommandId nudge, OptionalLong nudgeSequence,
            long settleStamp) {
        queue.underLock(() -> {
            lane.reactions().rebase(rampId, member, units, nudge, nudgeSequence, settleStamp);
            return Boolean.TRUE;
        });
    }

    /** Marks the nudge only if it is still queued or running on its member, read under the ramp's lock. */
    void markIfPending(CommandId rampId, ResourceId member, CommandId nudge) {
        queue.underLock(() -> {
            lane.reactions().markIfPending(rampId, member, nudge);
            return Boolean.TRUE;
        });
    }

    void clearRebase(CommandId rampId, CommandId nudge) {
        queue.underLock(() -> {
            lane.reactions().clearRebase(rampId, nudge);
            return Boolean.TRUE;
        });
    }

    void pointAimed(CommandId rampId, double units) {
        queue.underLock(() -> {
            lane.pointAimed(rampId, units);
            return Boolean.TRUE;
        });
    }

    void pointRefused(CommandId rampId) {
        queue.underLock(() -> {
            lane.pointRefused(rampId);
            return Boolean.TRUE;
        });
    }

    boolean commitPausing(CommandId rampId) {
        return queue.underLock(() -> lane.commitPausing(rampId));
    }

    /**
     * Queues a point for the ramp, if this queue's lock is free. The scheduler's shared thread calls it, so it never
     * waits for the lock: a miss leaves the ramp due for the next wake.
     *
     * @return false only if the lock was busy
     */
    boolean tryEnqueuePoint(RampPoint point) {
        return queue.tryUnderLock(0, () -> {
            if (!queue.isClosed()) {
                lane.acceptPoint(point);
            }
            return Boolean.TRUE;
        }).isPresent();
    }

    /** Ends the ramp and drops every point, if the lock is had within {@code nanos}; else the abort settles it. */
    boolean stop(long nanos) {
        return queue.tryUnderLock(nanos, () -> {
            lane.abandon();
            return Boolean.TRUE;
        }).isPresent();
    }
}
