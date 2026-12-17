package org.gregochr.home.sonos.command;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RoomStates;

/** The runners of the volume commands: one room's set and step, and a whole group's. */
final class VolumeRunners {

    private final VolumeRunner room;
    private final GroupVolumeRunner group;

    VolumeRunners(SonosTransport transport, RoomStates states, HouseholdLocks locks, SonosRamps ramps) {
        this.room = new VolumeRunner(transport, states, locks, ramps);
        this.group = new GroupVolumeRunner(transport, states, locks, ramps);
    }

    Outcome.Executed set(Run run, SetVolumeSpec spec) throws InterruptedException, HouseholdLocks.LockWaitException {
        return room.set(run, spec);
    }

    Outcome.Executed step(Run run, VolumeStepSpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        return room.step(run, spec);
    }

    Outcome.Executed group(Run run, GroupVolumeSpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        return group.run(run, spec);
    }
}
