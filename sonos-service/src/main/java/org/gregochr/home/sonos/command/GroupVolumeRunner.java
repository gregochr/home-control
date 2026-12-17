package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Setting every room of a room's group to one volume, each capped at its own maximum. It writes other rooms' volume,
 * so before it takes the volume lock it supersedes the {@code set-volume} commands still queued on each member (an
 * older intent must not land afterwards) and waits for the ones a worker had already taken, for a bounded time. The
 * members are the topology's: a member with no key is written too, under the global cap. A group whose coordinator
 * could not be accepted ends the command at once, with nothing swept. A member whose output is fixed is skipped; a
 * member that fails does not stop the rest, and the first failure is the outcome. Afterwards every member's settling
 * is cleared and its state read again.
 *
 * <p>The volume lock V is the one of the coordinator the topology showed, and a link thread can regroup a speaker
 * without T. So V alone does not order this command against a newer set-volume on a member that moved to another
 * group. Each member is written under that member's own volume-write lock W: the check that no newer command wrote
 * it, the device write and the record are atomic under it, and the lock is let go before the next member. The group
 * is also compared with the one planned for under T for reading, and again under each member's W (a regroup is
 * published without T, so the waits for V and for W can outlast the read before them); a change ends the command as
 * {@code group-changed} before the next write (finding B8, docs/H5-REVIEW.md). Nothing here takes V or C while
 * holding W.
 */
final class GroupVolumeRunner {

    private static final Logger LOG = LoggerFactory.getLogger(GroupVolumeRunner.class);

    private final SonosTransport transport;
    private final RoomStates states;
    private final HouseholdLocks locks;
    private final SonosRamps ramps;

    GroupVolumeRunner(SonosTransport transport, RoomStates states, HouseholdLocks locks, SonosRamps ramps) {
        this.ramps = ramps;
        this.transport = transport;
        this.states = states;
        this.locks = locks;
    }

    Outcome.Executed run(Run run, GroupVolumeSpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        DeviceOutcomes.Usable first = DeviceOutcomes.usable(group(run));
        if (!first.ok()) {
            return first.failure();
        }
        Group seen = first.group();
        List<GroupTarget> targets = GroupTarget.of(seen, states.published(), states.maxVolume());
        CommandLedger ledger = run.context().ledger();
        // Every ramp that tracks a member ends before anything is written (the ramp on this room ends in its queue).
        for (GroupTarget target : targets) {
            if (target.resource().isPresent()) {
                ramps.cancelCovering(ledger, target.resource().get(), run, CancelReason.OVERRIDDEN);
            }
        }
        // No lock is held here. An older command that a worker already took needs T for reading, and T is fair: if
        // a writer queued meanwhile, that command would wait behind it, and a read hold taken here would keep the
        // writer waiting for us.
        OlderCommands.await(ledger, sweep(ledger, targets, run.command().id()),
            OlderCommands.limit(run.lockDeadline()));
        return locks.underTopologyRead(run.lockDeadline(), () -> {
            DeviceOutcomes.Usable current = DeviceOutcomes.usable(group(run));
            Outcome.Executed outcome;
            if (!current.ok()) {
                outcome = current.failure();
            } else if (DeviceOutcomes.sameGroup(seen, Optional.of(current.group()))) {
                outcome = write(run, spec, seen, targets);
            } else {
                outcome = DeviceOutcomes.groupChanged();
            }
            return outcome;
        });
    }

    private Optional<Group> group(Run run) {
        return transport.topology().flatMap(topology -> topology.groupOf(run.room().player()));
    }

    /** Writes every member under the volume lock, then clears settling and re-reads each member's state. */
    private Outcome.Executed write(Run run, GroupVolumeSpec spec, Group group, List<GroupTarget> targets)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        Outcome.Executed outcome = locks.underVolume(group.coordinator(), run.lockDeadline(),
            () -> setAll(run, spec, group, targets));
        targets.forEach(target -> {
            target.resource().ifPresent(resource -> run.context().ledger()
                .clearSettling(resource, SonosKinds.VOLUME_AND_GROUPING));
            transport.refresh(target.player(), EventService.RENDERING_CONTROL);
        });
        return outcome;
    }

    /** Removes what is queued on each keyed member and collects the older command still running on it. */
    private static List<OlderCommands.Older> sweep(CommandLedger ledger, List<GroupTarget> targets,
                                                   CommandId id) {
        List<OlderCommands.Older> running = new ArrayList<>();
        for (GroupTarget target : targets) {
            target.resource().ifPresent(resource -> ledger.supersedeQueued(resource, SonosKinds.VOLUME, id)
                .runningBefore().ifPresent(older -> running.add(new OlderCommands.Older(resource, older))));
        }
        return running;
    }

    private Outcome.Executed setAll(Run run, GroupVolumeSpec spec, Group group, List<GroupTarget> targets)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        Outcome.Executed first = null;
        boolean wrote = false;
        int stale = 0;
        for (GroupTarget target : targets) {
            if (states.fixedVolume(target.player())) {
                LOG.info("Group volume skipped a fixed-volume room room={}", target.label());
                continue;
            }
            Member member = writeMember(run, spec, group, target);
            if (member.regrouped()) {
                LOG.info("Group volume stopped, the group changed while it waited room={}", target.label());
                return DeviceOutcomes.groupChanged();
            }
            if (member.result() == null) {
                LOG.info("Group volume skipped a room a newer command already wrote room={}", target.label());
                stale++;
                continue;
            }
            wrote = true;
            if (first == null && member.result() instanceof CallResult.Failure<Void> failure) {
                first = DeviceOutcomes.failed(failure, "volume/" + target.label());
            }
        }
        if (first != null) {
            return first;
        }
        if (!wrote) {
            return stale > 0 ? new Outcome.DroppedStale() : DeviceOutcomes.fixedVolume();
        }
        return new Outcome.Succeeded(false, null);
    }

    /**
     * What one member's write came to: the call's result, or null when a newer command had already written the
     * member; or that the group is no longer the one planned for, so nothing was written.
     */
    private record Member(CallResult<Void> result, boolean regrouped) {
    }

    /**
     * Writes one member under its own W. Empty-handed (a null result) when a newer command (a play's volume, say)
     * already wrote this member, so this older one must not; that is judged first, so a member a newer command
     * regrouped and wrote is skipped as stale and the rest of the group is still written (finding B8). Then the group
     * is read again (a regroup is published without T, so the group read before the waits for V and for W may be
     * stale), and a change writes nothing. Then the device call and the record, under the one lock.
     */
    private Member writeMember(Run run, GroupVolumeSpec spec, Group group, GroupTarget target)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        return locks.underVolumeWrite(target.player(), run.lockDeadline(), () -> {
            if (newerApplied(run, target)) {
                return new Member(null, false);
            }
            if (!DeviceOutcomes.sameGroup(group, group(run))) {
                return new Member(null, true);
            }
            CallResult<Void> result = transport.setVolume(target.player(), Math.min(spec.requested(), target.cap()),
                run.callDeadline());
            if (!(result instanceof CallResult.Failure<Void>)) {
                target.resource().ifPresent(resource -> run.context().ledger().recordApplied(resource,
                    SonosKinds.VOLUME, run.command().id()));
            }
            return new Member(result, false);
        });
    }

    private boolean newerApplied(Run run, GroupTarget target) {
        return target.resource().map(resource -> run.context().ledger().newerApplied(resource, SonosKinds.VOLUME,
            run.command().id())).orElse(false);
    }
}
