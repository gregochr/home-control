package org.gregochr.home.platform.core.command;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * The service's pacing of its ramps (STEP-9 2.3). Hue's is the bridge-wide budget, Sonos's is the curve's own schedule.
 * Both are read from the scheduler's shared thread, so neither may block or take a lock.
 */
public interface RampPacer {

    /**
     * Says when a ramp next wants a point.
     *
     * @param ramp the ramp as published
     * @param nowTick the ticker's reading
     * @return the tick the next point is due at, or empty to wait for the ramp's end
     */
    Optional<Long> nextCall(RampView ramp, long nowTick);

    /**
     * Picks which of the ramps that are due may issue a point now: the shared budget.
     *
     * @param due the ramps that are due
     * @param nowTick the ticker's reading
     * @return the ramps that issue a point, in the order to issue them
     */
    List<RampView> choose(Collection<RampView> due, long nowTick);
}
