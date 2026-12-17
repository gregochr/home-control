package org.gregochr.home.sonos.testing;

import java.time.Duration;

import org.gregochr.home.platform.core.command.RunnerWakes;
import org.gregochr.home.platform.core.testing.Eventually;

/**
 * Moves a ramping {@link SonosRig}'s manual clock a second at a time without relying on how quickly the threads run.
 * A plain step of the clock is unreliable for two reasons, and the pump answers each without moving time past what
 * the test asked for:
 * <ul>
 *   <li>the runner arms its next wake only after a point's result has been taken, so a step made at that moment can
 *       find no wake yet, or a point not yet queued, and "no point in flight" is then true before the point began;
 *   <li>a pass that finds a queue's lock busy (a worker still finishing the command before) hands the ramp nothing and
 *       arms a retry a quarter of a second ahead, on a clock the test is not moving. So after each step the pump
 *       repeats one pass at the current time until a pass leaves nothing undone: that is the retry taken early, and
 *       it ends whatever the schedule.
 * </ul>
 * Only then does it wait for the point that pass queued to finish.
 */
public final class RampPump {

    private RampPump() {
    }

    /**
     * Moves time on a second at a time, letting every point that falls due finish before the next second.
     *
     * @param rig a rig made by {@link SonosRig#ramping}
     * @param room the number of the room whose ramp is watched for its point in flight
     * @param seconds how many seconds to move
     */
    public static void advance(SonosRig rig, int room, int seconds) {
        awaitTracked(rig, room);
        for (int second = 0; second < seconds; second++) {
            rig.scheduler.advance(Duration.ofSeconds(1));
            settle(rig, room);
        }
    }

    /**
     * Repeats the runner's pass at the current time until it leaves nothing undone, then waits for the point.
     *
     * @param rig a rig made by {@link SonosRig#ramping}
     * @param room the number of the room whose ramp is watched for its point in flight
     */
    public static void settle(SonosRig rig, int room) {
        awaitTracked(rig, room);
        Eventually.await("the runner's pass to leave nothing undone", () -> RunnerWakes.passIsComplete(rig.ramps));
        Eventually.await("the point to finish", () -> rig.queues.ledger().ramp(rig.room(room))
            .map(view -> !view.pointInFlight()).orElse(true));
    }

    /**
     * Waits until the runner tracks the room's ramp, if one is installed. The ramp is published before the runner is
     * told of it, so a test that moves the clock the moment the ramp can be read can pass the time a point is due at
     * before any pass can see the ramp: the point is then never issued, which a loaded machine shows.
     *
     * @param rig a rig made by {@link SonosRig#ramping}
     * @param room the number of the room whose ramp is waited for
     */
    public static void awaitTracked(SonosRig rig, int room) {
        Eventually.await("the runner to track the installed ramp",
            () -> rig.queues.ledger().ramp(rig.room(room)).isEmpty() || RunnerWakes.tracking(rig.ramps) > 0);
    }
}
