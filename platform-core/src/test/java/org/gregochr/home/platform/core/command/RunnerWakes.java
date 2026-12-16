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
}
