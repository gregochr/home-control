package org.gregochr.home.sonos.command;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RampPoint;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RoomStates;

/**
 * The ramp half of the runners: the starter that installs a ramp, the runner of its points, the cancel hooks the other
 * runners call, and the transport runner a ramp's own pause goes through.
 */
final class RampRunners {

    private final SonosRamps ramps;
    private final TransportRunner transports;
    private final SonosRampStarter starter;
    private final VolumeRampRunner points;

    RampRunners(SonosTransport transport, RoomStates states, HouseholdLocks locks, SonosRampSettings settings) {
        this(transport, states, locks, settings, new CommandCounts(transport));
    }

    RampRunners(SonosTransport transport, RoomStates states, HouseholdLocks locks, SonosRampSettings settings,
                CommandCounts counts) {
        this.ramps = new SonosRamps(states);
        this.transports = new TransportRunner(transport, locks, ramps, counts);
        this.starter = new SonosRampStarter(transport, states, settings.maxActive());
        this.points = new VolumeRampRunner(transport, states, locks, settings,
            new CoordinatorHold(locks, transport, counts::acting));
    }

    SonosRamps ramps() {
        return ramps;
    }

    TransportRunner transports() {
        return transports;
    }

    Outcome.Executed start(Run run, RampSpec spec) {
        return starter.start(run, spec);
    }

    Outcome.Executed point(Run run, RampPoint point) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        return points.point(run, point);
    }
}
