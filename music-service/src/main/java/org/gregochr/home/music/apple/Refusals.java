package org.gregochr.home.music.apple;

import java.util.Map;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;

/** The problems a search can end in. */
final class Refusals {

    private Refusals() {
    }

    static CommandRejectedException busy() {
        return of(ProblemType.BUSY, "Busy", "Apple is already being asked as much as it may be; try again shortly");
    }

    static CommandRejectedException unavailable(String detail) {
        return of(ProblemType.SOURCE_UNAVAILABLE, "Source unavailable", detail);
    }

    static CommandRejectedException shuttingDown() {
        return of(ProblemType.SHUTTING_DOWN, "Shutting down", "The service is stopping");
    }

    private static CommandRejectedException of(ProblemType type, String title, String detail) {
        return new CommandRejectedException(new Problem(type, title, detail, Map.of()));
    }
}
