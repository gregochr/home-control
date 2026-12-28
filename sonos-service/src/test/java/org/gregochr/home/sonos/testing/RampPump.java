package org.gregochr.home.sonos.testing;

import java.time.Duration;

import org.gregochr.home.platform.core.command.RunnerWakes;
import org.gregochr.home.platform.core.testing.Eventually;

/**
 * Moves a {@link SonosRig}'s scheduler while a volume ramp runs, without relying on how quickly the threads run. A
 * second of the clock is only moved once every step due before it has settled: a point has finished on its worker, and
 * a pass of the runner made after that found nothing more to issue. Without that pass a slow worker lets the clock
 * pass over a step, which the product then rightly never writes (a late call takes the curve's level at the time it is
 * made, docs/STEP-9.md 2.4). Waiting only for the point is not enough, because the runner arms its next wake when the
 * worker pokes it, which is after the point can be seen to have finished. A pass that finds a queue lock busy is
 * repeated, as the retry it arms is on a clock the test is not moving.
 *
 * <p>A test that means a step to be overtaken moves the clock itself, with {@code rig.scheduler.advance}.
 */
public final class RampPump {

    private RampPump() {
    }

    /**
     * Moves the rig's scheduler {@code seconds} one second at a time, with every step due settled before each move and
     * after the last.
     *
     * @param rig the rig
     * @param room the number of the room the ramp is on
     * @param seconds how many seconds to move
     */
    public static void advance(SonosRig rig, int room, int seconds) {
        settle(rig, room);
        for (int second = 0; second < seconds; second++) {
            rig.scheduler.advance(Duration.ofSeconds(1));
            settle(rig, room);
        }
    }

    /**
     * Waits for every step due now, of any ramp, to have settled, and leaves the runner's next wake armed.
     *
     * @param rig the rig
     * @param room the number of the room the ramp is on
     */
    public static void settle(SonosRig rig, int room) {
        awaitTracked(rig, room);
        Eventually.await("every step due to have settled",
            () -> RunnerWakes.stepsSettled(rig.ramps, rig.queues));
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
