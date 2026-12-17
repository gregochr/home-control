package org.gregochr.home.sonos.testing;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.command.RampPacer;
import org.gregochr.home.platform.core.command.RampRunner;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.sonos.command.SonosRampPacing;
import org.gregochr.home.sonos.command.SonosRampSettings;
import org.gregochr.home.sonos.command.SonosRampWatch;
import org.gregochr.home.sonos.room.RoomStates;

/** The ramp runner of a ramping rig: the service's own pacing and watch, on the rig's manual time. */
final class RigRamps {

    private RigRamps() {
    }

    static RampRunner runner(CommandQueues queues, QueueDependencies deps, RoomStates states, LongSupplier ticker) {
        SonosRampPacing pacing = new SonosRampPacing();
        SonosRampWatch watch = new SonosRampWatch(states, ticker, SonosRampSettings.DEFAULT.markLifeNanos());
        return new RampRunner(queues, deps, new RampPacer() {
            @Override
            public Optional<Long> nextCall(RampView ramp, long nowTick) {
                return pacing.nextCall(ramp, nowTick);
            }

            @Override
            public List<RampView> choose(Collection<RampView> due, long nowTick) {
                return pacing.choose(due, nowTick);
            }

            @Override
            public void declined(RampView ramp) {
                pacing.declined(ramp);
            }
        }, watch::onReport);
    }
}
