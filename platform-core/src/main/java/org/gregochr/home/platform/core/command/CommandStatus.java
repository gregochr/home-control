package org.gregochr.home.platform.core.command;

import java.time.Instant;
import java.util.Objects;

/**
 * Where a command is now: queued, running, or finished with an outcome.
 *
 * @param commandId the command
 * @param command the command's name
 * @param phase queued, running or final
 * @param outcome the final outcome, and only then
 * @param clientId the caller, or null if not known
 * @param enqueuedAt when the command was accepted (a merged command keeps the earlier time), or null
 * @param startedAt when it started running; null if it has not, or never did
 * @param finishedAt when it ended; null unless it is final
 */
public record CommandStatus(CommandId commandId, String command, Phase phase, Outcome outcome, String clientId,
        Instant enqueuedAt, Instant startedAt, Instant finishedAt) {

    /** The stages of a command's life. */
    public enum Phase {
        /** Waiting in its resource's queue. */
        QUEUED,
        /** Being executed. */
        RUNNING,
        /** Finished; the outcome is set. */
        FINAL
    }

    /**
     * Checks that the outcome is present exactly when the command is final.
     *
     * @throws NullPointerException if the ID, name or phase is null
     * @throws IllegalArgumentException if the outcome does not match the phase
     */
    public CommandStatus {
        Objects.requireNonNull(commandId, "commandId");
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(phase, "phase");
        if ((phase == Phase.FINAL) != (outcome != null)) {
            throw new IllegalArgumentException("A final status has an outcome, and no other has: " + phase);
        }
    }

    /**
     * Describes a command without its caller and times.
     *
     * @param commandId the command
     * @param command the command's name
     * @param phase queued, running or final
     * @param outcome the final outcome, and only then
     */
    public CommandStatus(CommandId commandId, String command, Phase phase, Outcome outcome) {
        this(commandId, command, phase, outcome, null, null, null, null);
    }

    /**
     * Tells whether a waiter may stop here: the command finished and was not merged or superseded.
     *
     * @return true for a terminal outcome
     */
    public boolean terminal() {
        return phase == Phase.FINAL && outcome.terminal();
    }
}
