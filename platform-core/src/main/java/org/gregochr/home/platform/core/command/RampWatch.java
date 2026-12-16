package org.gregochr.home.platform.core.command;

/**
 * The service's judgement of the reports of a device that a ramp is driving (STEP-9 2.3). It is a pure hook: it runs
 * under the resource's queue lock, so it must be fast, take no lock and call nothing out. The queue calls it only once
 * the ramp has landed a call, and never once the ramp is ending, so it needs to check neither; it is given the previous
 * report too, so it can act on a change rather than a state.
 */
@FunctionalInterface
public interface RampWatch {

    /** A watch that never acts. */
    RampWatch NEVER = (previous, reported, ramp) -> WatchResult.NONE;

    /**
     * Judges a report.
     *
     * @param previous what the resource reported before, or null
     * @param reported what it reports now
     * @param ramp the ramp the device is driven by, as published
     * @return what to do
     */
    WatchResult onReport(Object previous, Object reported, RampView ramp);
}
