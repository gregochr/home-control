package org.gregochr.home.hue.catalogue;

import java.util.Map;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;

/** The problems hue-service raises itself, whether it refuses a request or fails a command. */
public final class HueProblems {

    private HueProblems() {
    }

    /**
     * The bridge is offline, or no catalogue exists yet: a client must never take that for a bad name.
     *
     * @return the 503 to throw
     */
    public static CommandRejectedException bridgeOffline() {
        return new CommandRejectedException(offline("The bridge is offline or has not been read yet"));
    }

    /**
     * A key that names nothing the catalogue has, or a resource that has left the bridge.
     *
     * @return the 404 to throw
     */
    public static CommandRejectedException unknownResource() {
        return new CommandRejectedException(unknown("No such room, zone or scene"));
    }

    /**
     * A body that breaks a rule.
     *
     * @param detail which field and what is wrong with it
     * @return the 400 to throw
     */
    public static CommandRejectedException invalid(String detail) {
        return new CommandRejectedException(new Problem(ProblemType.INVALID_REQUEST, "Invalid request", detail,
            Map.of()));
    }

    /**
     * A problem for a command whose bridge call showed the resource is gone.
     *
     * @param detail what happened
     * @return the problem
     */
    public static Problem unknown(String detail) {
        return new Problem(ProblemType.UNKNOWN_RESOURCE, "Unknown resource", detail, Map.of());
    }

    /**
     * A problem for a restore of a group that has no snapshot: a 409 under {@code Prefer: wait}, so that a client
     * can fall back to something else.
     *
     * @return the problem, with {@code reason: no-snapshot}
     */
    public static Problem noSnapshot() {
        return new Problem(ProblemType.CONFLICT, "Conflict", "The room or zone has no snapshot to restore",
            Map.of("reason", "no-snapshot"));
    }

    /**
     * A problem for a bridge that could not be reached.
     *
     * @param detail what happened
     * @return the problem
     */
    public static Problem offline(String detail) {
        return new Problem(ProblemType.DEVICE_OFFLINE, "Device offline", detail, Map.of());
    }
}
