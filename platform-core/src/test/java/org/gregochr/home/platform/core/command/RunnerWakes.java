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
        return runner.wakeFor() != RampRunner.RETRY;
    }
}
