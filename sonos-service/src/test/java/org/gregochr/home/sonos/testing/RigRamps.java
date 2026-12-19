package org.gregochr.home.sonos.testing;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.command.RampPacer;
import org.gregochr.home.platform.core.command.RampRunner;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.RampWatch;
import org.gregochr.home.platform.core.command.WatchResult;
import org.gregochr.home.sonos.command.SonosRampPacing;
import org.gregochr.home.sonos.command.SonosRampSettings;
import org.gregochr.home.sonos.command.SonosRampWatch;
import org.gregochr.home.sonos.room.RoomStates;

/** The ramp runner of a ramping rig: the service's own pacing and watch, on the rig's manual time. */
final class RigRamps {

    private static final Map<RampRunner, AtomicInteger> JUDGED = Collections.synchronizedMap(new WeakHashMap<>());

    private RigRamps() {
    }

    /** How many reports the runner's watch has judged. */
    static int judged(RampRunner runner) {
        return JUDGED.get(runner).get();
    }

    static RampRunner runner(CommandQueues queues, QueueDependencies deps, RoomStates states, LongSupplier ticker) {
        AtomicInteger judged = new AtomicInteger();
        SonosRampPacing pacing = new SonosRampPacing();
        SonosRampWatch watch = new SonosRampWatch(states, ticker, SonosRampSettings.DEFAULT.markLifeNanos(),
            SonosRampSettings.DEFAULT.stops());
        RampRunner runner = new RampRunner(queues, deps, new RampPacer() {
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
                judged.incrementAndGet();
                return watch.onReport(previous, reported, ramp);
            }

            @Override
            public void onPausing(Object previous, Object reported, RampView ramp) {
                watch.onPausing(reported, ramp);
            }
        });
        JUDGED.put(runner, judged);
        return runner;
    }
}
