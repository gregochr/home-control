package org.gregochr.home.platform.core.problem;

import java.util.Objects;

/**
 * Thrown when a request or command is refused before it is accepted: an unknown resource, a full queue, a device
 * known to be offline, a shutdown in progress or too many event subscribers.
 */
public class CommandRejectedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The problem to report. Problems are immutable, but not serializable, hence transient. */
    private final transient Problem problem;

    /**
     * Creates the exception.
     *
     * @param problem the problem to report to the caller
     * @throws NullPointerException if {@code problem} is null
     */
    public CommandRejectedException(Problem problem) {
        super(Objects.requireNonNull(problem, "problem").title());
        this.problem = problem;
    }

    /**
     * Returns the problem to report to the caller.
     *
     * @return the problem
     */
    public Problem problem() {
        return problem;
    }
}
