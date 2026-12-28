package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.command.RunnerWakes;
import org.gregochr.home.platform.core.testing.Eventually;

/**
 * Moves a {@link HueRig}'s scheduler until something the runner does has happened, without relying on how quickly
 * the threads run. The clock is not moved while a step is in flight, and after a move the pump waits until every step
 * due has settled, so that a slow worker cannot let the clock pass over a step; where a test means a step to stay in
 * flight it says so by the method it calls, and where it means one to be overtaken it moves the clock itself. Two
 * things also make a plain step of the clock unreliable, and the pump answers each without moving time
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

    /**
     * Steps by {@code step}, pumps until the bridge has had {@code count} requests at {@code path}, and waits for
     * every step due to have settled. No step is in flight when the clock is moved.
     */
    static void advanceUntilRequests(HueRig rig, Duration step, String path, int count) {
        awaitNoStepInFlight(rig);
        releaseUntilRequests(rig, step, path, count);
        Eventually.await("every step due to have settled",
            () -> RunnerWakes.stepsSettled(rig.runner, rig.queues));
    }

    /**
     * As {@link #advanceUntilRequests}, but steps may be left in flight once the requests have arrived, held back by
     * the bridge or waiting for the limiter's next slot, so nothing is waited for after.
     */
    static void advanceUntilRequestsLeavingInFlight(HueRig rig, Duration step, String path, int count) {
        awaitNoStepInFlight(rig);
        releaseUntilRequests(rig, step, path, count);
    }

    /**
     * Steps by {@code step} and pumps until the bridge has had {@code count} requests at {@code path}, waiting for no
     * step before or after: for a step already in flight and waiting for the clock, which the move is what lets go.
     */
    static void releaseUntilRequests(HueRig rig, Duration step, String path, int count) {
        pump(rig, step, () -> rig.kit.fake().requestsTo(path).size() >= count, count + " requests to " + path);
    }

    /**
     * Steps by {@code step}, then pumps until {@code count} callers have begun to wait for the clock. Their steps are
     * left in flight, for {@link #releaseUntilRequests} to move the clock for.
     */
    static void advanceUntilWaits(HueRig rig, Duration step, int count) {
        pump(rig, step, () -> rig.kit.waits() >= count, count + " waits to begin");
    }

    private static void awaitNoStepInFlight(HueRig rig) {
        Eventually.await("the steps in flight to finish", () -> !RunnerWakes.stepInFlight(rig.queues));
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
