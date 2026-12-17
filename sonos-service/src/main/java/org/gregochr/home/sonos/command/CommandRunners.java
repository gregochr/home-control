package org.gregochr.home.sonos.command;

import java.time.Duration;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RampPoint;
import org.gregochr.home.platform.core.time.Waiter;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RoomStates;

/** The runner of each kind of command, built once, and the one place that picks the runner for a spec. */
final class CommandRunners {

    private final RampRunners ramps;
    private final VolumeRunners volumes;
    private final TopologyRunners topology;
    private final MuteRunner mutes;

    CommandRunners(SonosTransport transport, RoomStates states, HouseholdLocks locks,
                   Runnable refreshFavourites, Waiter waiter, Duration verifyCap, SonosRampSettings ramp) {
        this.ramps = new RampRunners(transport, states, locks, ramp);
        this.volumes = new VolumeRunners(transport, states, locks, ramps.ramps());
        this.topology = new TopologyRunners(transport, states, locks, refreshFavourites, waiter, verifyCap,
            ramps.ramps());
        this.mutes = new MuteRunner(transport);
    }

    Outcome.Executed point(Run run, RampPoint point) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        return ramps.point(run, point);
    }

    Outcome.Executed run(Run run, SonosSpec spec) throws InterruptedException, HouseholdLocks.LockWaitException {
        return switch (spec) {
            case TransportSpec transport -> ramps.transports().commanded(run, transport);
            case RampSpec ramp -> ramps.start(run, ramp);
            case SetVolumeSpec set -> volumes.set(run, set);
            case VolumeStepSpec step -> volumes.step(run, step);
            case GroupVolumeSpec group -> volumes.group(run, group);
            case GroupingSpec grouping -> topology.group(run, grouping);
            case PlaySpec play -> topology.play(run, play);
            case MuteSpec mute -> mutes.run(run, mute);
        };
    }
}
