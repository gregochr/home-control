package org.gregochr.home.sonos.testing;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.command.RampPacer;
import org.gregochr.home.platform.core.command.RampRunner;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.RampWatch;
import org.gregochr.home.platform.core.command.WatchResult;
import org.gregochr.home.sonos.command.ReloadWindows;
import org.gregochr.home.sonos.command.SonosRampPacing;
import org.gregochr.home.sonos.command.SonosRampSettings;
import org.gregochr.home.sonos.command.SonosRampWatch;
import org.gregochr.home.sonos.room.RoomStates;

/** The ramp runner of a ramping rig: the service's own pacing and watch, on the rig's manual time. */
final class RigRamps {

    private final AtomicInteger judged = new AtomicInteger();
    private final RampRunner runner;

    /** The runner wiring of a rig. */
    static RigRamps of(CommandQueues queues, QueueDependencies deps, RoomStates states, LongSupplier ticker,
                       ReloadWindows windows) {
        return new RigRamps(queues, deps, states, ticker, windows);
    }

    private RigRamps(CommandQueues queues, QueueDependencies deps, RoomStates states, LongSupplier ticker,
                     ReloadWindows windows) {
        SonosRampPacing pacing = new SonosRampPacing();
        SonosRampWatch watch = new SonosRampWatch(states, ticker, SonosRampSettings.DEFAULT.markLifeNanos(),
            SonosRampSettings.DEFAULT.stops(), windows);
        this.runner = new RampRunner(queues, deps, new RampPacer() {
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
        }, new RampWatch() {
            @Override
            public WatchResult onReport(Object previous, Object reported, RampView ramp) {
                WatchResult result = watch.onReport(previous, reported, ramp);
                judged.incrementAndGet();
                return result;
            }

            @Override
            public void onPausing(Object previous, Object reported, RampView ramp) {
                watch.onPausing(reported, ramp);
            }
        });
    }

    /** The runner, which pairs the service's own pacing and watch. */
    RampRunner runner() {
        return runner;
    }

    /** How many reports the watch has finished judging (not counting a verdict still being applied). */
    int judged() {
        return judged.get();
    }
}
