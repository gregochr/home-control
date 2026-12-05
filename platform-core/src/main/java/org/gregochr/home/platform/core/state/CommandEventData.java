package org.gregochr.home.platform.core.state;

import java.util.Objects;

import org.gregochr.home.platform.core.problem.Problem;

/**
 * The data of a {@code command} event: one command's final outcome.
 *
 * @param commandId the command's ID
 * @param command the command's name, such as {@code volume-up}
 * @param status the outcome
 * @param intoCommandId the surviving command, for {@code superseded} and {@code merged}; otherwise null
 * @param noop true when a pair of commands cancelled out; null when it does not apply
 * @param problem why the command failed; null unless it failed
 */
public record CommandEventData(String commandId, String command, CommandEventStatus status, String intoCommandId,
        Boolean noop, Problem problem) {

    /**
     * Checks the required parts.
     *
     * @throws NullPointerException if {@code commandId}, {@code command} or {@code status} is null
     */
    public CommandEventData {
        Objects.requireNonNull(commandId, "commandId");
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(status, "status");
    }
}
