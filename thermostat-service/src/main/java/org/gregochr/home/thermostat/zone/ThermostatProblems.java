package org.gregochr.home.thermostat.zone;

import java.util.Map;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;

/** The problems thermostat-service raises itself, whether it refuses a request or fails a command. */
public final class ThermostatProblems {

    private ThermostatProblems() {
    }

    /**
     * The thermostat is offline.
     *
     * @return the 503 to throw
     */
    public static CommandRejectedException offline() {
        return new CommandRejectedException(new Problem(ProblemType.DEVICE_OFFLINE, "Device offline",
            "The thermostat is offline", Map.of()));
    }

    /**
     * A key that names no zone.
     *
     * @return the 404 to throw
     */
    public static CommandRejectedException unknownZone() {
        return new CommandRejectedException(unknown());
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
     * A problem for a command whose zone is gone.
     *
     * @return the problem
     */
    public static Problem unknown() {
        return new Problem(ProblemType.UNKNOWN_RESOURCE, "Unknown resource", "No such zone", Map.of());
    }
}
