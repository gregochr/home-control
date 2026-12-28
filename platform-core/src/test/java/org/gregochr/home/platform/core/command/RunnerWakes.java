package org.gregochr.home.platform.core.command;

/**
 * Lets a test in another module run a ramp runner's pass by hand, as the runner's own platform tests do (it ships in
 * the test-fixtures jar).
 */
public final class RunnerWakes {

    private RunnerWakes() {
    }

    /**
     * Returns a task that makes one pass of the runner, as its scheduled wake does.
     *
     * @param runner the runner
     * @return the task, to hand to the test's scheduler so the pass runs on the scheduler's thread
     */
    public static Runnable pass(RampRunner runner) {
        return runner::wake;
    }

    /**
     * Makes one pass of the runner, as its scheduled wake does, and says whether it left nothing undone.
     *
     * @param runner the runner
     * @return false if the pass found a queue's lock busy, or could not give a due ramp its point, so that it armed a
     *     retry on the clock; the caller repeats the pass at the same time until it is true
     */
    public static boolean passIsComplete(RampRunner runner) {
        return runner.wakeFor().complete();
    }

    /**
     * Returns whether any ramp has a point queued or running: a step that has been issued and has not settled.
     *
     * @param queues the service's queues
     * @return true while a step is in flight
     */
    public static boolean stepInFlight(CommandQueues queues) {
        return queues.rampLink().views().stream().anyMatch(RampView::pointInFlight);
    }

    /**
     * Says whether every step due at the current time has settled and the runner's next wake is armed, making a pass
     * to find out. A test that moves time by hand waits for this before it moves the clock again. A complete pass alone
     * does not say it: a pass skips a ramp whose point is still in flight, so the step that fell due meanwhile is
     * issued only by a pass made after the point has finished, and the runner arms that one only when the worker pokes
     * it, which may be after the test has moved on.
     *
     * @param runner the runner
     * @param queues the queues the runner is attached to
     * @return false while a step is in flight, or if this pass left something undone or issued a step
     */
    public static boolean stepsSettled(RampRunner runner, CommandQueues queues) {
        return !stepInFlight(queues) && runner.wakeFor().complete() && !stepInFlight(queues);
    }

    /**
     * Returns how many ramps the runner is tracking. A ramp is published before the runner is told of it (the queue
     * lock is released first), so a test that moves its manual clock the moment the ramp can be read can move it
     * past a due point that no pass can see yet.
     *
     * @param runner the runner
     * @return the number of ramps it tracks
     */
    public static int tracking(RampRunner runner) {
        return runner.tracking();
    }
}
