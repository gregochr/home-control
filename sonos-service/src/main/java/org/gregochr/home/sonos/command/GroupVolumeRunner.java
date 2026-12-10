package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.Outcome;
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
 * <p>The volume lock is the one of the coordinator the topology showed. A link thread can regroup a speaker without T,
 * so once V is held the group is read again; if it is no longer the one the command planned for, nothing is written
 * and the command ends as {@code group-changed}. Without that, a newer set-volume on a member that moved to another
 * group would hold another V, and the older group write could land after it (finding B8, docs/H5-REVIEW.md).
 */
final class GroupVolumeRunner {

    private static final Logger LOG = LoggerFactory.getLogger(GroupVolumeRunner.class);

    private final SonosTransport transport;
    private final RoomStates states;
    private final HouseholdLocks locks;

    GroupVolumeRunner(SonosTransport transport, RoomStates states, HouseholdLocks locks) {
        this.transport = transport;
        this.states = states;
        this.locks = locks;
    }

    Outcome.Executed run(Run run, GroupVolumeSpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        Optional<Group> seen = group(run);
        Optional<Outcome.Failed> unusable = DeviceOutcomes.unusable(seen);
        if (unusable.isPresent()) {
            return unusable.get();
        }
        List<GroupTarget> targets = GroupTarget.of(seen.get(), states.published(), states.maxVolume());
        CommandLedger ledger = run.context().ledger();
        // No lock is held here. An older command that a worker already took needs T for reading, and T is fair: if
        // a writer queued meanwhile, that command would wait behind it, and a read hold taken here would keep the
        // writer waiting for us.
        OlderCommands.await(ledger, sweep(ledger, targets, run.command().id()),
            OlderCommands.limit(run.lockDeadline()));
        return locks.underTopologyRead(run.lockDeadline(), () -> {
            Optional<Group> current = group(run);
            Optional<Outcome.Failed> nowUnusable = DeviceOutcomes.unusable(current);
            Outcome.Executed outcome;
            if (nowUnusable.isPresent()) {
                outcome = nowUnusable.get();
            } else if (sameGroup(seen.get(), current.get())) {
                outcome = write(run, spec, seen.get(), targets);
            } else {
                outcome = DeviceOutcomes.groupChanged();
            }
            return outcome;
        });
    }

    private Optional<Group> group(Run run) {
        return transport.topology().flatMap(topology -> topology.groupOf(run.room().player()));
    }

    /** The same coordinator and the same members, whatever their order. */
    private static boolean sameGroup(Group before, Group now) {
        return before.coordinator().equals(now.coordinator())
            && Set.copyOf(before.members()).equals(Set.copyOf(now.members()));
    }

    /** Writes every member under the volume lock, then clears settling and re-reads each member's state. */
    private Outcome.Executed write(Run run, GroupVolumeSpec spec, Group group, List<GroupTarget> targets)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        Outcome.Executed outcome = locks.underVolume(group.coordinator(), run.lockDeadline(),
            () -> group(run).filter(now -> sameGroup(group, now)).isPresent() ? setAll(run, spec, targets) : null);
        if (outcome == null) {
            return DeviceOutcomes.groupChanged();
        }
        targets.forEach(target -> {
            target.resource().ifPresent(run.context().ledger()::clearSettling);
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

    private Outcome.Executed setAll(Run run, GroupVolumeSpec spec, List<GroupTarget> targets) {
        Outcome.Executed first = null;
        int attempted = 0;
        int stale = 0;
        for (GroupTarget target : targets) {
            if (states.fixedVolume(target.player())) {
                LOG.info("Group volume skipped a fixed-volume room room={}", target.label());
            } else if (newerApplied(run, target)) {
                LOG.info("Group volume skipped a room a newer command already wrote room={}", target.label());
                stale++;
            } else {
                attempted++;
                CallResult<Void> result = write(run, spec, target);
                if (first == null && result instanceof CallResult.Failure<Void> failure) {
                    first = DeviceOutcomes.failed(failure, "volume/" + target.label());
                }
            }
        }
        if (first != null) {
            return first;
        }
        if (attempted == 0) {
            return stale > 0 ? new Outcome.DroppedStale() : DeviceOutcomes.fixedVolume();
        }
        return new Outcome.Succeeded(false, null);
    }

    /** A newer command (a play's volume, say) has already written this member, so this older one must not. */
    private boolean newerApplied(Run run, GroupTarget target) {
        return target.resource().map(resource -> run.context().ledger().newerApplied(resource, SonosKinds.VOLUME,
            run.command().id())).orElse(false);
    }

    /** Writes one member and notes the write against the command, so older volume commands behind it drop. */
    private CallResult<Void> write(Run run, GroupVolumeSpec spec, GroupTarget target) {
        CallResult<Void> result = transport.setVolume(target.player(), Math.min(spec.requested(), target.cap()),
            run.callDeadline());
        if (!(result instanceof CallResult.Failure<Void>)) {
            target.resource().ifPresent(resource -> run.context().ledger().recordApplied(resource, SonosKinds.VOLUME,
                run.command().id()));
        }
        return result;
    }
}
