package org.gregochr.home.sonos.testing;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.command.RampRunner;
import org.gregochr.home.platform.core.command.RampWindow;
import org.gregochr.home.sonos.command.CommandCounts;
import org.gregochr.home.sonos.command.RampIntake;
import org.gregochr.home.sonos.command.SonosCommands;
import org.gregochr.home.sonos.room.RoomLookup;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosSettings;

/**
 * What a {@link SonosRig} needs before its queues exist: the late-bound queues, which the executor and the state
 * sink reach only when a command runs, and a count of the favourites refreshes asked for.
 */
final class RigWiring {

    private final AtomicReference<CommandQueues> queues = new AtomicReference<>();
    private final AtomicInteger refreshes = new AtomicInteger();
    private QueueDependencies deps;
    private RigRamps ramps;
    private volatile Runnable reportHook = () -> { };

    /** The sink of the rig's room states; it runs the report hook, on the publishing thread, for every report. */
    DeviceReports sink() {
        return new RigSink(queues(), () -> reportHook.run());
    }

    void onReport(Runnable action) {
        this.reportHook = action;
    }

    /** The command enqueue path of a rig, over its states and queues, with the ramp window the service defaults to. */
    SonosCommands commands(RoomStates states, FakeSonos sonos, CommandQueues bound, SonosSettings settings,
                           Clock clock, CommandCounts counts) {
        return new SonosCommands(new RoomLookup(states), sonos, bound, settings, refresh(),
            new RampIntake(new RampWindow(clock, Duration.ofHours(1), Duration.ofHours(4))), counts);
    }

    /** Keeps what the queues were built from, which a ramp runner is built from too. */
    void remember(QueueDependencies built) {
        this.deps = built;
    }

    /** Makes the rig's ramp runner, keeping its wiring, whose watch counts the reports it has judged. */
    RampRunner ramps(SonosRig rig) {
        this.ramps = RigRamps.of(rig.queues, deps, rig.states, rig.time.ticker(), rig.relayHook.windows);
        return ramps.runner();
    }

    /** How many reports the ramp watch has finished judging. */
    int judged() {
        return ramps.judged();
    }

    Supplier<CommandQueues> queues() {
        return queues::get;
    }

    void bind(CommandQueues bound) {
        queues.set(bound);
    }

    Runnable refresh() {
        return refreshes::incrementAndGet;
    }

    int refreshCount() {
        return refreshes.get();
    }
}
