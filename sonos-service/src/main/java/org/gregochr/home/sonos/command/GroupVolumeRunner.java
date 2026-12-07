package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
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
 */
final class GroupVolumeRunner {

    private static final Logger LOG = LoggerFactory.getLogger(GroupVolumeRunner.class);

    private final SonosTransport transport;
    private final RoomStates states;
    private final HouseholdLocks locks;
    private final Supplier<CommandQueues> queues;

    GroupVolumeRunner(SonosTransport transport, RoomStates states, HouseholdLocks locks,
                      Supplier<CommandQueues> queues) {
        this.transport = transport;
        this.states = states;
        this.locks = locks;
        this.queues = queues;
    }

    Outcome.Executed run(Run run, GroupVolumeSpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        Outcome.Executed outcome;
        try (HouseholdLocks.Hold ignored = locks.readTopology(run.lockDeadline())) {
            Optional<Group> group = transport.topology().flatMap(topology -> topology.groupOf(run.room().player()));
            Optional<Outcome.Failed> unusable = DeviceOutcomes.unusable(group);
            outcome = unusable.isPresent() ? unusable.get() : writeGroup(run, spec, group.get());
        }
        return outcome;
    }

    /** Sweeps the members' queues, waits for what was already running, then writes under the volume lock. */
    private Outcome.Executed writeGroup(Run run, GroupVolumeSpec spec, Group group) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        List<GroupTarget> targets = GroupTarget.of(group, states.catalogue(), states.maxVolume());
        CommandQueues commandQueues = queues.get();
        OlderCommands.await(commandQueues, sweep(commandQueues, targets, run.command().id()),
            OlderCommands.limit(run.context().clock(), run.lockDeadline()), run.context().clock());
        Outcome.Executed outcome;
        try (HouseholdLocks.Hold held = locks.volume(group.coordinator(), run.lockDeadline())) {
            outcome = setAll(run, spec, targets);
        }
        targets.forEach(target -> {
            target.resource().ifPresent(commandQueues::clearSettling);
            transport.refresh(target.player(), EventService.RENDERING_CONTROL);
        });
        return outcome;
    }

    /** Removes what is queued on each keyed member and collects the older command still running on it. */
    private static List<OlderCommands.Older> sweep(CommandQueues commandQueues, List<GroupTarget> targets,
                                                   CommandId id) {
        List<OlderCommands.Older> running = new ArrayList<>();
        for (GroupTarget target : targets) {
            target.resource().ifPresent(resource -> commandQueues.supersedeQueued(resource, SonosKinds.VOLUME, id)
                .runningBefore().ifPresent(older -> running.add(new OlderCommands.Older(resource, older))));
        }
        return running;
    }

    private Outcome.Executed setAll(Run run, GroupVolumeSpec spec, List<GroupTarget> targets) {
        Outcome.Executed first = null;
        int attempted = 0;
        for (GroupTarget target : targets) {
            if (states.fixedVolume(target.player())) {
                LOG.info("Group volume skipped a fixed-volume room room={}", target.label());
                continue;
            }
            attempted++;
            CallResult<Void> result = transport.setVolume(target.player(), Math.min(spec.requested(), target.cap()),
                run.callDeadline());
            if (first == null && result instanceof CallResult.Failure<Void> failure) {
                first = DeviceOutcomes.failed(failure, "volume/" + target.label());
            }
        }
        if (first != null) {
            return first;
        }
        return attempted == 0 ? DeviceOutcomes.fixedVolume() : new Outcome.Succeeded(false, null);
    }
}
