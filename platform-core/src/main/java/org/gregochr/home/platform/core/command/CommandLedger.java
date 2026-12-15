package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.CancelReason;

/**
 * What a running command may ask of the platform's queues besides its own work: the applied ledger, the settling
 * values and the sweep of older commands. A command reaches it through {@link ExecutionContext#ledger()}, so an
 * executor holds no reference to the queues, and no bean has to be fetched lazily around the cycle between the
 * executor and the queues (ADR-0003, amended 2026-12-10).
 *
 * <p><strong>The ledger methods</strong> ({@code recordApplied}, {@code newerApplied}) are the stale-write guard.
 * Each is atomic, and a recorded sequence is never lowered. A check followed by a device write followed by a record is
 * not atomic, and is correct only while the caller holds the device lock that serialises every writer of that family
 * on that resource (see each method).
 *
 * <p><strong>The supersession methods</strong> ({@code supersedeQueued}, {@code runningBefore}, {@code await}) are
 * provisional until D13 (ramps), which replaces the sweep with a cancellable ramp and may reshape them.
 *
 * <p>The methods fail with {@link IllegalArgumentException} for a resource that is not registered. The queues'
 * implementation is package-private; a context made without queues carries {@link #unavailable()}.
 */
public interface CommandLedger {

    /**
     * Notes that a command applied something of a family to a resource, so an older command of the family that
     * reaches the device later can tell. Call it only once the device has been written.
     *
     * <p>Locking: the call is atomic (a max-merge on one map) and takes no queue lock. It is correct only while the
     * caller holds the device lock that serialises every writer of the family on that resource, from the
     * {@link #newerApplied} check to this record. On Sonos that is the volume lock V of the coordinator, read from
     * the topology under the topology read lock T, or T for writing (which excludes every volume writer).
     *
     * <p>An outside regroup (a link thread changes the topology without T) can hand two commands for one room
     * different V locks (finding B8, H6c.2). So on Sonos V alone is not that device lock: the check, the device write
     * and the record are atomic under the per-player volume-write lock W(p), and T write also suffices because W is
     * only taken under T. Every writer of a room takes the same W whatever group it thinks the room is in.
     *
     * @param resource the resource
     * @param family the family
     * @param by the command that applied; a command that is unknown or has expired has no sequence, and nothing is
     *     recorded
     * @throws IllegalArgumentException if the resource is not registered
     */
    void recordApplied(ResourceId resource, CommandFamily family, CommandId by);

    /**
     * Tells whether a command accepted after {@code command} has already applied something of the family to the
     * resource. A command that holds its device lock and finds this true should end as {@code dropped_stale} without
     * writing.
     *
     * <p>Locking: the read is atomic and takes no queue lock. It is a safe guard only under the same device lock as
     * {@link #recordApplied}, held from this check to the record; anywhere else the answer may be out of date by the
     * time it is used.
     *
     * @param resource the resource
     * @param family the family
     * @param command the command asking; one that is unknown or has expired is never found stale
     * @return true if a newer command applied
     * @throws IllegalArgumentException if the resource is not registered
     */
    boolean newerApplied(ResourceId resource, CommandFamily family, CommandId command);

    /**
     * Gives up a resource's settling values and recomputes its desired state. Call it after the device write.
     *
     * <p>Locking: it takes the resource's queue lock itself, then the state store's lock, as a device report does, so
     * it may race a report: the two are serialised by the queue lock and {@code desired} ends right either way. The
     * caller must not hold a lock ranked below the queue lock.
     *
     * @param resource the resource
     * @throws IllegalArgumentException if the resource is not registered
     */
    void clearSettling(ResourceId resource);

    /**
     * Gives up the settling values of the named families only, and recomputes the resource's desired state. A
     * settling value of any other family is kept.
     *
     * <p>Locking: as {@link #clearSettling(ResourceId)}.
     *
     * @param resource the resource
     * @param families the families whose settling values are given up; an empty set gives up nothing
     * @throws IllegalArgumentException if the resource is not registered
     */
    void clearSettling(ResourceId resource, Set<CommandFamily> families);

    /**
     * Removes the queued commands of a family on one resource that were accepted before {@code into}, and records
     * each as superseded by it. Provisional until D13 (ramps).
     *
     * <p>Locking: it takes that one queue's lock and no other, so a caller sweeping several resources never holds two.
     *
     * @param resource the resource whose queue is swept
     * @param family the family to sweep
     * @param into the superseding command
     * @return how many were removed, and the running command that came before, if any
     * @throws IllegalArgumentException if the resource is not registered or {@code into} is unknown or expired
     */
    Sweep supersedeQueued(ResourceId resource, CommandFamily family, CommandId into);

    /**
     * Names the running command of a family on one resource that was accepted before {@code into}, and changes
     * nothing. Provisional until D13 (ramps).
     *
     * <p>Locking: it takes that one queue's lock and no other.
     *
     * @param resource the resource whose queue is read
     * @param family the family
     * @param into the later command
     * @return the running command, or empty if the queue is idle or its running command does not qualify
     * @throws IllegalArgumentException if the resource is not registered or {@code into} is unknown or expired
     */
    Optional<CommandId> runningBefore(ResourceId resource, CommandFamily family, CommandId into);

    /**
     * Waits for a command to be final, for at most {@code patience}. Provisional until D13 (ramps).
     *
     * <p>Locking: none is taken here; the caller must hold no device lock while it waits, or the command waited for
     * may need that lock to finish.
     *
     * @param id the command
     * @param patience how long to wait
     * @return a future that completes with the command's status, final or not, when it is final or the wait ends;
     *     it fails if the command is unknown or has expired
     */
    CompletableFuture<CommandStatus> await(CommandId id, Duration patience);

    /**
     * Cancels the ramp installed on a resource, and the ramp commands waiting to start there, and drops the points
     * (STEP-9 2.8). It is idempotent. It takes that one queue's lock and no other.
     *
     * @param resource the resource the ramp is on
     * @param reason why
     * @param by the command that cancels it, or null
     * @param olderThan if present, only a ramp accepted before this acceptance sequence is cancelled
     * @return completes when the point that was running, if any, has finished
     * @throws IllegalArgumentException if the resource is not registered
     */
    CompletableFuture<Void> cancelRamp(ResourceId resource, CancelReason reason, CommandId by,
            OptionalLong olderThan);

    /**
     * As {@link #cancelRamp(ResourceId, CancelReason, CommandId, OptionalLong)}, whatever its age.
     *
     * @param resource the resource the ramp is on
     * @param reason why
     * @param by the command that cancels it, or null
     * @return completes when the point that was running, if any, has finished
     */
    default CompletableFuture<Void> cancelRamp(ResourceId resource, CancelReason reason, CommandId by) {
        return cancelRamp(resource, reason, by, OptionalLong.empty());
    }

    /**
     * Cancels one ramp, the installed one, if it is still the ramp the caller judged; a ramp that replaced it in the
     * meantime is left alone (STEP-9 2.4). It takes that one queue's lock and no other.
     *
     * @param resource the resource the ramp is on
     * @param rampId the ramp the caller judged
     * @param reason why
     * @return completes when the point that was running, if any, has finished
     * @throws IllegalArgumentException if the resource is not registered
     */
    CompletableFuture<Void> cancelInstalledRamp(ResourceId resource, CommandId rampId, CancelReason reason);

    /**
     * Notes that a nudge to a member of a ramp is about to run, so that when it finishes the ramp can move to the
     * level it left (R3, R4, R23). The worker calls it when it takes the nudge; a mark expires on its own.
     *
     * @param rampResource the resource the ramp is on
     * @param rampId the ramp the nudge was judged against: nothing is marked if another ramp is installed by now
     * @param member the member the nudge is for
     * @param nudge the nudge's command ID
     */
    void markRebase(ResourceId rampResource, CommandId rampId, ResourceId member, CommandId nudge);

    /**
     * Returns the sequence of the newest command a resource has applied, for a ramp's starter to record with the
     * level it reads, so the ramp can tell a write it has seen from one it has not.
     *
     * @param resource the resource
     * @return the sequence, or 0 if it has applied none
     */
    long appliedSequence(ResourceId resource);

    /**
     * Moves the ramp on a resource to a level a member was left at, and drops the mark of the nudge that left it.
     *
     * @param rampResource the resource the ramp is on
     * @param rampId the ramp the caller judged: a ramp that replaced it is left alone
     * @param member the member
     * @param units the level, in the ramp's scale units
     * @param nudge the nudge, or null if none held a mark; a nudge whose mark is gone (it expired) rebases nothing
     * @param settleStamp where this rebase falls in the order the ramp's levels reached the devices, taken from
     *     {@code RampLink.nextSettleStamp} when the nudge settled or the report was judged; a ramp that has already
     *     been moved by a later one is not moved back
     */
    void rebaseRamp(ResourceId rampResource, CommandId rampId, ResourceId member, int units, CommandId nudge,
            long settleStamp);

    /**
     * Drops the mark of a nudge that left nothing to rebase to (it failed, or was refused).
     *
     * @param rampResource the resource the ramp is on
     * @param rampId the ramp the caller judged: a ramp that replaced it keeps its marks
     * @param nudge the nudge
     */
    void clearRebase(ResourceId rampResource, CommandId rampId, CommandId nudge);

    /**
     * The ramp installed on a resource, as last published; it takes no lock.
     *
     * @param resource the resource
     * @return the ramp, or empty
     * @throws IllegalArgumentException if the resource is not registered
     */
    Optional<RampView> ramp(ResourceId resource);

    /**
     * The commit point of a ramp that ends by pausing (STEP-9 2.9): from here the ramp can no longer be cancelled.
     *
     * @param resource the resource the ramp is on
     * @param rampId the ramp
     * @return true if the ramp is the installed one and is now committed
     */
    boolean commitPausing(ResourceId resource, CommandId rampId);

    /**
     * Returns a ledger that throws on every call, for a context made without queues (a test of an executor that
     * never touches the ledger).
     *
     * @return the ledger
     */
    static CommandLedger unavailable() {
        return Unavailable.INSTANCE;
    }
}
