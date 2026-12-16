package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.testing.Eventually;

/**
 * Moves a {@link HueRig}'s scheduler until something the runner does has happened. The runner arms its next wake only
 * after a point's result has been taken, so a step made at that moment can find no wake yet; a wake armed after the
 * step is due at the clock, and a zero advance runs it at that same time on the clock, whatever the schedule did.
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
        Eventually.await(what, () -> {
            rig.scheduler.advance(Duration.ZERO);
            return reached.getAsBoolean();
        });
    }
}
