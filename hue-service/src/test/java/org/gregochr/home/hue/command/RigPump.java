package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.command.RunnerWakes;
import org.gregochr.home.platform.core.testing.Eventually;

/**
 * Moves a {@link HueRig}'s scheduler until something the runner does has happened, without relying on how quickly
 * the threads run. Two things make a plain step of the clock unreliable, and the pump answers each without moving time
 * past what the test asked for:
 * <ul>
 *   <li>the runner arms its next wake only after a point's result has been taken, so a step made at that moment can
 *       find no wake yet: a wake armed after the step is due at the clock, and a zero advance runs it at that same
 *       time on the clock, whatever the schedule did;
 *   <li>a pass that finds a queue's lock busy (a worker still finishing the command before) hands the ramp nothing
 *       and arms a retry a quarter of a second ahead, on a clock the test is not moving. So each round also runs one
 *       pass of the runner at the current time, which is that retry taken early: it repeats until the lock is free,
 *       so the wait ends whatever the schedule, and no time passes that the test did not ask for.
 * </ul>
 */
final class RigPump {

    private RigPump() {
    }

    /** Steps by {@code step}, then pumps until the bridge has had {@code count} requests at {@code path}. */
    static void advanceUntilRequests(HueRig rig, Duration step, String path, int count) {
        pump(rig, step, () -> rig.kit.fake().requestsTo(path).size() >= count, count + " requests to " + path);
    }

    /** Steps by {@code step}, then pumps until {@code count} callers have begun to wait for the clock. */
    static void advanceUntilWaits(HueRig rig, Duration step, int count) {
        pump(rig, step, () -> rig.kit.waits() >= count, count + " waits to begin");
    }

    private static void pump(HueRig rig, Duration step, BooleanSupplier reached, String what) {
        rig.scheduler.advance(step);
        Runnable pass = RunnerWakes.pass(rig.runner);
        Eventually.await(what, () -> {
            rig.scheduler.schedule(pass, Duration.ZERO);
            rig.scheduler.advance(Duration.ZERO);
            return reached.getAsBoolean();
        });
    }
}
