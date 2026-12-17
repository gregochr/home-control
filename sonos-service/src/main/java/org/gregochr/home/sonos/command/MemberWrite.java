package org.gregochr.home.sonos.command;

import java.util.Optional;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.SonosTransport;

/**
 * The one place a group member's volume is written on behalf of a command that writes a whole group: a ramp's step and
 * end, a group volume, and the volume steps of a play (an ArchUnit rule keeps every other class from calling
 * {@code setVolume}, except a set-volume or step command writing its own room). It takes the member's own
 * volume-write lock W and, once it is held and after the last lock wait, judges and writes in one step.
 *
 * <p>In that step, in this order: the caller's {@link Member#stale} (a newer command wrote the room, or a ramp's
 * override), then, when the command planned for a group, a re-read of the room's group from the link's cache and a
 * comparison with it ({@code sameGroup}), then {@link Member#volume} (the level, and whatever the caller does as the
 * call is about to go out), the call, and {@link Member#written}. A regroup is published by the link without any lock,
 * so the group the command read before its waits for V and W may be stale; and a held lock cannot stop the topology
 * changing, so <strong>nothing waits between the group check and the call</strong>: no lock is taken and no other call
 * is made there.
 */
final class MemberWrite {

    /** What a member's write came to. */
    enum Kind {
        /** The caller's {@code stale} said not to write. */
        SKIPPED,
        /** The group is no longer the planned one; nothing was written. */
        REGROUPED,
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
    }

    /** What the caller judges and records, under the member's W. */
    interface Member {

        /** True if the member must not be written (a newer command wrote it, or the ramp was overridden). */
        boolean stale();

        /** The level to write, called after the group check and just before the call. */
        int volume();

        /** Called under W with the speaker's answer. */
        void written(CallResult<Void> result);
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
