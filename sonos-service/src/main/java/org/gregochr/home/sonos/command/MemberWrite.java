package org.gregochr.home.sonos.command;

import java.util.Optional;
import java.util.OptionalLong;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.ResourceReads;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.SonosKinds;

/**
 * The one place a group member's volume is written on behalf of a command that writes a whole group: a ramp's step and
 * end, a group volume, and the volume steps of a play (an ArchUnit rule keeps every other class from calling
 * {@code setVolume}, except a set-volume or step command writing its own room). It takes the member's own
 * volume-write lock W and, once it is held and after the last lock wait, judges and writes in one step.
 *
 * <p>The order under W is fixed, and it is the rule of this class: <strong>first everything that can block, then the
 * final checks, then the send, and nothing runs between the last check and the send.</strong>
 * <ol>
 *   <li>{@link Member#prepare}: the caller's blocking step for everything its final checks will read (finding a
 *       queue and a command's sequence takes the queues' monitor). Then {@link Member#aim}, the other blocking step (a
 *       ramp tells its queue what the call aims at, which takes the queue's lock; an aim whose send a check then
 *       stops is taken back by the caller when no member of the point reached a speaker).</li>
 *   <li>The final checks, none of which takes a lock, a monitor or a queue turn: {@link Member#gone} (the ramp is no
 *       longer the installed one, or the point was fenced: a read of the ramp's published view and of a volatile
 *       flag); {@link Member#stale} (a newer command wrote the room: a read of the published view and of a
 *       concurrent map); and, when the command planned for a group, a re-read of the room's group from the link's
 *       cache (a volatile read) and a comparison with it ({@code sameGroup}). Stale is judged before the group, so a
 *       member regrouped and written by a newer command is skipped as stale and the rest of the group is still
 *       written.</li>
 *   <li>The call, {@link Member#volume} being the level (a computation), and then {@link Member#written}, which only
 *       records (lock-free reads and atomic updates of the applied log).</li>
 * </ol>
 * A regroup is published by the link without any lock, and a cancel lands without W, so what was read before a wait
 * may be stale after it, and a held lock cannot stop either: the checks are therefore made after every wait there is,
 * and <strong>nothing waits between the last check and the call</strong>: no lock is taken, no queue is entered and no
 * other call is made there.
 */
final class MemberWrite {

    /** What a member's write came to. */
    enum Kind {
        /** The caller's {@code stale} said not to write. */
        SKIPPED,
        /** The group is no longer the planned one; nothing was written. */
        REGROUPED,
        /** The caller's {@code gone} said so (a ramp no longer installed, or a fenced point); nothing was written. */
        GONE,
        /** Every check passed and, as asked, no call was made. */
        CHECKED,
        /** A call was made; see the result. */
        WROTE
    }

    /**
     * What a member's write came to.
     *
     * @param kind what happened
     * @param call the speaker's answer when a call was made, else null
     */
    record Result(Kind kind, CallResult<Void> call) {

        /** The failure the call came to, or null if no call was made or it did not fail. */
        Outcome.Failed failure() {
            return call instanceof CallResult.Failure<Void> failure ? DeviceOutcomes.failed(failure) : null;
        }

        /** True if a failed call may have reached the speaker, so what it aimed at may yet land. */
        boolean mayHaveReached() {
            return !(call instanceof CallResult.Failure<Void> failure) || !DeviceOutcomes.notDelivered(failure);
        }
    }

    /** What the caller judges and records, under the member's W. */
    interface Member {

        /**
         * The caller's step that finds everything its final checks read (a queue's lock-free reads, a command's
         * sequence), called first under W, always. It can block (those lookups take the queues' monitor), which is why
         * it is here and not in {@link #gone} or {@link #stale}, which may not.
         */
        default void prepare() {
        }

        /**
         * The caller's step that can block, called first under W and only when a call is to be made. Nothing is
         * assumed to still hold afterwards: every check is made after it.
         */
        default void aim() {
        }

        /** True if the whole command is over (a ramp no longer installed, a fenced point). Takes no lock. */
        default boolean gone() {
            return false;
        }

        /** True if the member must not be written (a newer command wrote it, or the ramp was overridden). No lock. */
        boolean stale();

        /** The level to write: a computation that waits for nothing. */
        int volume();

        /** Called under W with the speaker's answer. */
        void written(CallResult<Void> result);
    }

    /**
     * A member written by a command that is not a ramp: stale if a command accepted after this one has written the
     * room, written at the volume asked, and recorded as this command's write (a member with no key has no ledger
     * entry, so is never stale and records nothing).
     *
     * @param run the command
     * @param target the member
     * @param volume the volume asked, before the member's cap
     * @return what the helper judges and records
     */
    static Member ofCommand(Run run, GroupTarget target, int volume) {
        return new Member() {
            private ResourceReads reads;
            private OptionalLong sequence = OptionalLong.empty();

            @Override
            public void prepare() {
                target.resource().ifPresent(resource -> {
                    reads = run.context().ledger().reads(resource);
                    sequence = run.context().ledger().sequenceOf(run.command().id());
                });
            }

            @Override
            public boolean stale() {
                return reads != null && sequence.isPresent()
                    && reads.newerApplied(SonosKinds.VOLUME, sequence.getAsLong());
            }

            @Override
            public int volume() {
                return volume;
            }

            @Override
            public void written(CallResult<Void> call) {
                if (!(call instanceof CallResult.Failure<Void>)) {
                    target.resource().ifPresent(resource -> run.context().ledger().recordApplied(resource,
                        SonosKinds.VOLUME, run.command().id()));
                }
            }
        };
    }

    private final HouseholdLocks locks;
    private final SonosTransport transport;

    MemberWrite(HouseholdLocks locks, SonosTransport transport) {
        this.locks = locks;
        this.transport = transport;
    }

    /**
     * Writes one member under its own W.
     *
     * @param run the command
     * @param planned the group the command planned for, or empty when the caller has just read the household directly
     *     under T for writing (the cache may then lag it, so there is nothing to compare with)
     * @param target the member
     * @param member what the caller judges and records
     * @param send false for a check that writes nothing (a ramp's end that goes nowhere)
     * @return what came of it
     * @throws InterruptedException if interrupted while waiting
     * @throws HouseholdLocks.LockWaitException if W is not free in time
     */
    Result write(Run run, Optional<Group> planned, GroupTarget target, Member member, boolean send)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        return locks.underVolumeWrite(target.player(), run.lockDeadline(), () -> {
            member.prepare();
            if (send) {
                member.aim();
            }
            if (member.gone()) {
                return new Result(Kind.GONE, null);
            }
            if (member.stale()) {
                return new Result(Kind.SKIPPED, null);
            }
            if (planned.isPresent() && !DeviceOutcomes.sameGroup(planned.get(), transport.topology()
                .flatMap(topology -> topology.groupOf(run.room().player())))) {
                return new Result(Kind.REGROUPED, null);
            }
            if (!send) {
                return new Result(Kind.CHECKED, null);
            }
            CallResult<Void> call = transport.setVolume(target.player(), Math.min(member.volume(), target.cap()),
                run.callDeadline());
            member.written(call);
            return new Result(Kind.WROTE, call);
        });
    }
}
