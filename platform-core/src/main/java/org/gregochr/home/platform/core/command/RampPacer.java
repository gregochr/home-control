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
     * <p>The runner does not ask about a ramp that {@linkplain RampView#noop() goes nowhere}: it issues only that
     * ramp's end, at the end, and the end's executor makes no device call unless {@code thenOff}. After an end that
     * did not land, the runner keeps at least a quarter of a second before it issues the next, whatever this says.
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

    /**
     * Tells the pacer that a ramp it chose did not get its point, because the ramp's queue lock was busy when the
     * runner tried it. A pacer that noted the choice (so as not to issue the same point twice) must forget it, or
     * the point is lost: the runner looks again a quarter of a second later and would find the ramp already served.
     * The default does nothing, for a pacer that keeps no note.
     *
     * @param ramp the ramp as published, which was chosen and not served
     */
    default void declined(RampView ramp) {
    }
}
