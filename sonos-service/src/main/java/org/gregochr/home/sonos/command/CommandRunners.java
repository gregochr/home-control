package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.time.Waiter;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RoomStates;

/** The runner of each kind of command, built once, and the one place that picks the runner for a spec. */
final class CommandRunners {

    private final TransportRunner transports;
    private final VolumeRunner volumes;
    private final GroupVolumeRunner groupVolumes;
    private final GroupRunner groupings;
    private final PlayRunner plays;

    CommandRunners(SonosTransport transport, RoomStates states, HouseholdLocks locks,
                   Supplier<CommandQueues> queues, Runnable refreshFavourites, Waiter waiter, Duration verifyCap) {
        TopologyWork work = new TopologyWork(transport, states, queues, waiter, verifyCap);
        this.transports = new TransportRunner(transport, locks);
        this.volumes = new VolumeRunner(transport, states, locks, queues);
        this.groupVolumes = new GroupVolumeRunner(transport, states, locks, queues);
        this.groupings = new GroupRunner(transport, states, locks, work);
        this.plays = new PlayRunner(transport, states, locks, new PlayWrites(transport, states, queues, work),
            refreshFavourites);
    }

    Outcome.Executed run(Run run, SonosSpec spec) throws InterruptedException, HouseholdLocks.LockWaitException {
        return switch (spec) {
            case TransportSpec transport -> transports.run(run, transport);
            case SetVolumeSpec set -> volumes.set(run, set);
            case VolumeStepSpec step -> volumes.step(run, step);
            case GroupVolumeSpec group -> groupVolumes.run(run, group);
            case GroupingSpec grouping -> groupings.run(run, grouping);
            case PlaySpec play -> plays.run(run, play);
        };
    }
}
