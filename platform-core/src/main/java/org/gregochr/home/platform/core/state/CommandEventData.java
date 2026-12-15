package org.gregochr.home.platform.core.state;

import java.time.Instant;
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
 * @param clientId the caller's {@code X-Client-Id}, or null when unknown
 * @param enqueuedAt when the command was accepted (a merged command keeps the earlier time), or null
 * @param startedAt when it started running; null for a command that never started
 * @param finishedAt when it ended, or null
 * @param cancelReason why a {@code cancelled} command was cancelled; otherwise null
 * @param byCommandId the command that cancelled it, where one did; otherwise null
 */
public record CommandEventData(String commandId, String command, CommandEventStatus status, String intoCommandId,
        Boolean noop, Problem problem, String clientId, Instant enqueuedAt, Instant startedAt, Instant finishedAt,
        CancelReason cancelReason, String byCommandId) {

    /**
     * Checks the required parts.
     *
     * @throws NullPointerException if {@code commandId}, {@code command} or {@code status} is null
     * @throws IllegalArgumentException if a {@code cancelled} status has no {@code cancelReason}, or another status
     *     has a {@code cancelReason} or a {@code byCommandId}
     */
    public CommandEventData {
        Objects.requireNonNull(commandId, "commandId");
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(status, "status");
        boolean cancelled = status == CommandEventStatus.CANCELLED;
        if (cancelled != (cancelReason != null) || !cancelled && byCommandId != null) {
            throw new IllegalArgumentException("cancelReason and byCommandId belong to the cancelled status alone");
        }
    }

    /**
     * Creates the data without the caller and the times.
     *
     * @param commandId the command's ID
     * @param command the command's name
     * @param status the outcome
     * @param intoCommandId the surviving command, or null
     * @param noop true when a pair of commands cancelled out, or null
     * @param problem why the command failed, or null
     */
    public CommandEventData(String commandId, String command, CommandEventStatus status, String intoCommandId,
            Boolean noop, Problem problem) {
        this(commandId, command, status, intoCommandId, noop, problem, null, null, null, null, null, null);
    }

    /**
     * Creates the data of a command that was not cancelled, with the caller and the times.
     *
     * @param commandId the command's ID
     * @param command the command's name
     * @param status the outcome, never {@code cancelled}
     * @param intoCommandId the surviving command, or null
     * @param noop true when a pair of commands cancelled out, or null
     * @param problem why the command failed, or null
     * @param clientId the caller's ID, or null
     * @param enqueuedAt when the command was accepted, or null
     * @param startedAt when it started, or null
     * @param finishedAt when it ended, or null
     * @throws IllegalArgumentException if the status is {@code cancelled}, which needs a reason
     */
    public CommandEventData(String commandId, String command, CommandEventStatus status, String intoCommandId,
            Boolean noop, Problem problem, String clientId, Instant enqueuedAt, Instant startedAt,
            Instant finishedAt) {
        this(commandId, command, status, intoCommandId, noop, problem, clientId, enqueuedAt, startedAt, finishedAt,
            null, null);
    }

    /**
     * Returns this data with the caller and the times set.
     *
     * @param client the caller's ID, or null
     * @param enqueued when the command was accepted, or null
     * @param started when it started, or null
     * @param finished when it ended, or null
     * @return the data with those four members
     */
    public CommandEventData withCaller(String client, Instant enqueued, Instant started, Instant finished) {
        return new CommandEventData(commandId, command, status, intoCommandId, noop, problem, client, enqueued,
            started, finished, cancelReason, byCommandId);
    }

    /**
     * Creates the data of a cancelled command.
     *
     * @param commandId the command's ID
     * @param command the command's name
     * @param reason why it was cancelled
     * @param by the command that cancelled it, or null
     * @return the data, with status {@code cancelled}
     * @throws NullPointerException if {@code commandId}, {@code command} or {@code reason} is null
     */
    public static CommandEventData cancelled(String commandId, String command, CancelReason reason, String by) {
        Objects.requireNonNull(reason, "reason");
        return new CommandEventData(commandId, command, CommandEventStatus.CANCELLED, null, null, null, null, null,
            null, null, reason, by);
    }
}
