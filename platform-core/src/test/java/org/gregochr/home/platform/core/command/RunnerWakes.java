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
