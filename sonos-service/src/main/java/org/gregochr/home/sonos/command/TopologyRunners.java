package org.gregochr.home.sonos.command;

import java.time.Duration;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.time.Waiter;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RoomStates;

/** The runners of the commands that change what a room plays or who it plays with: grouping and play. */
final class TopologyRunners {

    private final GroupRunner groupings;
    private final PlayRunner plays;

    TopologyRunners(SonosTransport transport, RoomStates states, HouseholdLocks locks, Runnable refreshFavourites,
                    Waiter waiter, Duration verifyCap, SonosRamps ramps, RelayHook relay,
                    CoordinatorHold.Sending acting) {
        TopologyWork work = new TopologyWork(transport, states, waiter, verifyCap);
        this.groupings = new GroupRunner(transport, states, locks, work);
        this.plays = new PlayRunner(transport, states, locks, work, refreshFavourites, ramps,
            new PlayRelay(relay, transport, states), acting);
    }

    Outcome.Executed group(Run run, GroupingSpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        return groupings.run(run, spec);
    }

    Outcome.Executed play(Run run, PlaySpec spec) throws InterruptedException, HouseholdLocks.LockWaitException {
        return plays.run(run, spec);
    }
}
