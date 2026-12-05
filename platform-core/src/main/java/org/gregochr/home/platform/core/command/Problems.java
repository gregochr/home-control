package org.gregochr.home.platform.core.command;

import java.util.Map;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;

/**
 * The problems the queues raise themselves.
 */
final class Problems {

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
}
