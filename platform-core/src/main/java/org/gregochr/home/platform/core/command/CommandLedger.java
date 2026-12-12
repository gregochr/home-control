package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.gregochr.home.platform.core.ResourceId;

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
     * Returns a ledger that throws on every call, for a context made without queues (a test of an executor that
     * never touches the ledger).
     *
     * @return the ledger
     */
    static CommandLedger unavailable() {
        return Unavailable.INSTANCE;
    }
}
