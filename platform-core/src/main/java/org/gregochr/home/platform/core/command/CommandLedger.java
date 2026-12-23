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
     * As {@link #recordApplied(ResourceId, CommandFamily, CommandId)}, by an acceptance sequence instead of a command.
     * A ramp records each member's writes by the member's own base sequence (STEP-9 2.4), which is not any command's
     * sequence once a nudge has raised it. The same locking applies.
     *
     * @param resource the resource
     * @param family the family
     * @param sequence the acceptance sequence the write is recorded as; an older one never lowers the number
     * @throws IllegalArgumentException if the resource is not registered
     */
    void recordApplied(ResourceId resource, CommandFamily family, long sequence);

    /**
     * As {@link #newerApplied(ResourceId, CommandFamily, CommandId)}, by an acceptance sequence instead of a command:
     * whether a command accepted after {@code sequence} has already applied something of the family to the resource.
     * The same locking applies.
     *
     * @param resource the resource
     * @param family the family
     * @param sequence the acceptance sequence the caller's own writes are compared against
     * @return true if a newer command applied
     * @throws IllegalArgumentException if the resource is not registered
     */
    boolean newerApplied(ResourceId resource, CommandFamily family, long sequence);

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
     * <p>Order is the acceptance sequence, never the time a cancel runs: a command may cancel only what was accepted
     * before it, so a caller states the limit, and an older command that runs late leaves a newer ramp (and its
     * holds) alone. A cancel that is no command's passes {@code OptionalLong.empty()}, which it must justify.
     *
     * @param resource the resource the ramp is on
     * @param reason why
     * @param by the command that cancels it, or null
     * @param olderThan if present, only a ramp (or hold) accepted before this acceptance sequence is cancelled
     * @return completes when the point that was running, if any, has finished
     * @throws IllegalArgumentException if the resource is not registered
     */
    CompletableFuture<Void> cancelRamp(ResourceId resource, CancelReason reason, CommandId by,
            OptionalLong olderThan);

    /**
     * Cancels one ramp, the installed one, if it is still the ramp the caller judged; a ramp that replaced it in the
     * meantime is left alone (STEP-9 2.4). It takes that one queue's lock and no other. The cancelled outcome carries
     * {@code by} as {@code byCommandId}.
     *
     * <p>A command cancels only a ramp accepted before it: {@code olderThan} is the command's own sequence. A cancel
     * that no command made (a regroup the watch saw, a stop the speaker reported, a ramp point that found it was
     * overridden by a command newer than the ramp) is ordered by the judgement it acted on and passes empty.
     *
     * @param resource the resource the ramp is on
     * @param rampId the ramp the caller judged
     * @param reason why
     * @param by the command that cancels it, or null
     * @param olderThan if present, the ramp is cancelled only if it was accepted before this sequence
     * @return completes when the point that was running, if any, has finished
     * @throws IllegalArgumentException if the resource is not registered
     */
    CompletableFuture<Void> cancelInstalledRamp(ResourceId resource, CommandId rampId, CancelReason reason,
            CommandId by, OptionalLong olderThan);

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
     * Drops the mark of a nudge that left nothing to rebase to (it failed, or was refused).
     *
     * @param rampResource the resource the ramp is on
     * @param rampId the ramp the caller judged: a ramp that replaced it keeps its marks
     * @param nudge the nudge
     */
    void clearRebase(ResourceId rampResource, CommandId rampId, CommandId nudge);

    /**
     * Finds a resource's queue once and hands back its lock-free reads, for the final checks of a caller that must not
     * wait between its last check and its send. <strong>This call is a blocking step</strong> (it takes the queues'
     * registry monitor), so it is made before the final checks, never among them; {@link #newerApplied(ResourceId,
     * CommandFamily, long)} and {@link #ramp(ResourceId)} look the queue up on every call and so are not final checks.
     *
     * @param resource the resource
     * @return its reads, which wait for nothing
     * @throws IllegalArgumentException if the resource is not registered
     */
    ResourceReads reads(ResourceId resource);

    /**
     * The acceptance sequence of a command, which may be queued or running anywhere, or finished. <strong>A blocking
     * step</strong>: it looks through every queue, so it is made before the final checks, never among them.
     *
     * @param command the command
     * @return its sequence, or empty if it is unknown or has expired
     */
    OptionalLong sequenceOf(CommandId command);

    /**
     * The ramp installed on a resource, as last published; it takes no lock.
     *
     * @param resource the resource
     * @return the ramp, or empty
     * @throws IllegalArgumentException if the resource is not registered
     */
    Optional<RampView> ramp(ResourceId resource);

    /**
     * Tells whether a resource has a ramp accepted and not over: installed, or its command queued or resolving. A
     * caller that would disturb the device uses it, as a ramp that is about to start reads what it finds.
     *
     * <p>Locking: it takes no lock; it reads that one queue's published view, which holds a ramp command from before
     * its enqueue returns until the ramp is over. The default sees only an installed ramp, for a ledger of a test that
     * queues none.
     *
     * @param resource the resource
     * @return true if it has one
     * @throws IllegalArgumentException if the resource is not registered
     */
    default boolean rampAccepted(ResourceId resource) {
        return ramp(resource).isPresent();
    }

    /**
     * The commit point of a ramp that ends by pausing (STEP-9 2.9): from here the ramp can no longer be cancelled.
     *
     * @param resource the resource the ramp is on
     * @param rampId the ramp
     * @return true if the ramp is the installed one and is now committed
     */
    boolean commitPausing(ResourceId resource, CommandId rampId);

    /**
     * Tells the ramp what the call that is about to be sent aims at, before it is sent. A device that reports a
     * transition's target at once may be heard from before the point's result is taken, and the ramp judges that
     * report against the last two values it sent (STEP-9 2.6), so the value must be known when the call leaves.
     * Nothing happens if the ramp is not the installed one. If the call does not land, the aim is taken back when its
     * result arrives. The default does nothing, for a ledger of a test that runs no ramp.
     *
     * @param resource the resource the ramp is on
     * @param rampId the ramp
     * @param units the level the call aims at, in the ramp's units
     */
    default void pointAimed(ResourceId resource, CommandId rampId, double units) {
    }

    /**
     * Tells the ramp that the call it announced with {@link #pointAimed} was certainly not applied: the device refused
     * it, or it never reached the device. The aims of the call in progress are taken back at once, so the band falls
     * to the last aims that landed. A call that may have been applied (it timed out, or the connection was lost after
     * it was sent) must not be reported here: its aim stays in the band until a later call lands. Nothing happens if
     * the ramp is not the installed one. The default does nothing, for a ledger of a test that runs no ramp.
     *
     * @param resource the resource the ramp is on
     * @param rampId the ramp
     */
    default void pointRefused(ResourceId resource, CommandId rampId) {
    }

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
