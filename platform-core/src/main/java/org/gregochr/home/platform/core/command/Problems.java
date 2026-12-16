package org.gregochr.home.platform.core.command;

import java.util.LinkedHashMap;
import java.util.Map;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.RampState;

/**
 * The problems the queues raise themselves.
 */
final class Problems {

    static final String FAILED_STEP = "failedStep";

    private Problems() {
    }

    static CommandRejectedException unknownResource(ResourceId resource) {
        return new CommandRejectedException(new Problem(ProblemType.UNKNOWN_RESOURCE, "Unknown resource",
            "No resource " + resource.path(), Map.of()));
    }

    static CommandRejectedException deviceOffline(ResourceId resource) {
        return new CommandRejectedException(new Problem(ProblemType.DEVICE_OFFLINE, "Device offline",
            resource.path() + " is offline", Map.of()));
    }

    static CommandRejectedException queueFull(ResourceId resource) {
        return new CommandRejectedException(new Problem(ProblemType.QUEUE_FULL, "Queue full",
            "Too many commands are waiting for " + resource.path(), Map.of()));
    }

    static CommandRejectedException shuttingDown() {
        return new CommandRejectedException(new Problem(ProblemType.SHUTTING_DOWN, "Shutting down",
            "The service is shutting down", Map.of()));
    }

    static CommandRejectedException unknownCommand() {
        return new CommandRejectedException(new Problem(ProblemType.NOT_FOUND, "Unknown command",
            "No such command, or it has expired", Map.of()));
    }

    /** The detail never carries a stack trace or an exception message. */
    static Problem internal() {
        return new Problem(ProblemType.INTERNAL, "Internal error", "The command failed unexpectedly", Map.of());
    }

    /**
     * The problem a ramp ends with when its end never landed: the last failed point's, or an internal one, and
     * naming {@code ramp/end} as the failed step unless the point named one itself (a Sonos pause names its own).
     */
    static Problem endFailed(Problem last) {
        return failedAt(last, "ramp/end");
    }

    /** The problem as the ramp state reports it: its type and the step it failed at; null for no problem. */
    static RampState.LastProblem lastProblemOf(Problem problem) {
        return problem == null ? null
            : new RampState.LastProblem(problem.typeUri(), problem.extensions().get(FAILED_STEP));
    }

    /**
     * The problem a ramp ends with when it was past its commit point (its device being paused) and the device went
     * away: the last failed point's, or an internal one, naming {@code ramp/pause}.
     */
    static Problem pauseFailed(Problem last) {
        return failedAt(last, "ramp/pause");
    }

    private static Problem failedAt(Problem last, String step) {
        Problem base = last == null ? internal() : last;
        if (base.extensions().containsKey(FAILED_STEP)) {
            return base;
        }
        Map<String, String> extensions = new LinkedHashMap<>(base.extensions());
        extensions.put(FAILED_STEP, step);
        return new Problem(base.type(), base.title(), base.detail(), extensions);
    }

    /** The answer to a ramp that reaches install while the resource's ramp is past its commit point. */
    static Problem rampEnding() {
        return new Problem(ProblemType.CONFLICT, "Ramp ending",
            "The resource's current ramp is already ending and can no longer be replaced",
            Map.of("reason", "ramp-ending"));
    }
}
