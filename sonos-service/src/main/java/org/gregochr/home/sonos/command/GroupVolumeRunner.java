package org.gregochr.home.sonos.command;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Setting every room of a room's group to one volume, each capped at its own maximum. It writes other rooms' volume,
 * so before it takes the volume lock it supersedes the {@code set-volume} commands still queued on each member (an
 * older intent must not land afterwards). A member whose output is fixed is skipped; a member that fails does not
 * stop the rest, and the first failure is the outcome. Afterwards every member's settling is cleared and its state
 * read again.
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
        try (HouseholdLocks.Hold ignored = locks.readTopology(run.lockDeadline())) {
            Optional<Group> group = transport.topology().flatMap(topology -> topology.groupOf(run.room().player()));
            if (group.isEmpty()) {
                return DeviceOutcomes.gone();
            }
            List<Catalogue.RoomEntry> members = members(group.get());
            CommandQueues commandQueues = queues.get();
            members.forEach(member -> commandQueues.supersedeQueued(member.resource(), SonosKinds.VOLUME,
                run.command().id()));
            Outcome.Executed outcome;
            try (HouseholdLocks.Hold held = locks.volume(group.get().coordinator(), run.lockDeadline())) {
                outcome = setAll(run, spec, members);
            }
            members.forEach(member -> {
                commandQueues.clearSettling(member.resource());
                transport.refresh(member.player(), EventService.RENDERING_CONTROL);
            });
            return outcome;
        }
    }

    private List<Catalogue.RoomEntry> members(Group group) {
        Catalogue catalogue = states.catalogue();
        return group.members().stream().flatMap(player -> catalogue.roomOf(player).stream())
            .sorted(Comparator.comparing(room -> room.key().value())).toList();
    }

    private Outcome.Executed setAll(Run run, GroupVolumeSpec spec, List<Catalogue.RoomEntry> members) {
        Outcome.Executed first = null;
        int attempted = 0;
        for (Catalogue.RoomEntry member : members) {
            if (states.fixedVolume(member.player())) {
                LOG.info("Group volume skipped a fixed-volume room room={}", member.key());
                continue;
            }
            attempted++;
            CallResult<Void> result = transport.setVolume(member.player(), Math.min(spec.requested(),
                member.volumeCap()), run.callDeadline());
            if (first == null && result instanceof CallResult.Failure<Void> failure) {
                first = DeviceOutcomes.failed(failure, "volume/" + member.key());
            }
        }
        if (first != null) {
            return first;
        }
        return attempted == 0 ? DeviceOutcomes.fixedVolume() : new Outcome.Succeeded(false, null);
    }
}
