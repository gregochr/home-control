package org.gregochr.home.platform.core.command;

import java.util.Objects;
import java.util.Optional;

import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;

/**
 * How a command ended. A final outcome is terminal unless it points at the command that replaced this one.
 */
public sealed interface Outcome {

    /**
     * Maps the outcome to the {@code command} event payload.
     *
     * @param id the command
     * @param command the command's name
     * @return the event data
     */
    CommandEventData event(CommandId id, String command);

    /**
     * Returns the command that replaced this one.
     *
     * @return the survivor of a merge or supersession, or empty
     */
    default Optional<CommandId> survivor() {
        return Optional.empty();
    }

    /**
     * Returns this outcome pointing at another survivor (path compression); outcomes that replace nothing return
     * themselves.
     *
     * @param survivor the new survivor
     * @return the redirected outcome
     */
    default Outcome redirected(CommandId survivor) {
        return this;
    }

    /**
     * Tells whether a waiter may stop here.
     *
     * @return true unless the command was merged or superseded
     */
    default boolean terminal() {
        return survivor().isEmpty();
    }

    /** What an executor may return. */
    sealed interface Executed extends Outcome permits Succeeded, Failed, DroppedStale, Superseded, Ongoing {
    }

    /**
     * The command ran.
     *
     * @param noop true if it had no effect
     * @param applied the value actually set (a clamped volume), or null to use the frozen target
     */
    record Succeeded(boolean noop, Object applied) implements Executed {

        @Override
        public CommandEventData event(CommandId id, String command) {
            return new CommandEventData(id.toString(), command, CommandEventStatus.SUCCEEDED, null,
                noop ? Boolean.TRUE : null, null);
        }
    }

    /**
     * The command failed.
     *
     * @param problem why
     */
    record Failed(Problem problem) implements Executed {

        /**
         * Checks the problem.
         *
         * @throws NullPointerException if the problem is null
         */
        public Failed {
            Objects.requireNonNull(problem, "problem");
        }

        @Override
        public CommandEventData event(CommandId id, String command) {
            return new CommandEventData(id.toString(), command, CommandEventStatus.FAILED, null, null, problem);
        }
    }

    /**
     * The command did not run: it waited too long, the service shut down first, or (when an executor returns it) a
     * newer command of its family had already applied, so running it now would undo that one.
     */
    record DroppedStale() implements Executed {

        @Override
        public CommandEventData event(CommandId id, String command) {
            return new CommandEventData(id.toString(), command, CommandEventStatus.DROPPED_STALE, null, null, null);
        }
    }

    /**
     * A ramp command has begun a ramp (STEP-9 2.2): it is no outcome yet, only the start of one. The queue installs the
     * ramp in the same critical section that frees the worker, and the command stays running until the ramp ends.
     *
     * @param start what the ramp is
     */
    record Ongoing(RampStart start) implements Executed {

        @Override
        public CommandEventData event(CommandId id, String command) {
            throw new IllegalStateException("An ongoing ramp has no event: it is installed, never settled");
        }
    }

    /**
     * The command was running when the service shut down. The device may or may not have applied it, and its late
     * result is ignored.
     */
    record Abandoned() implements Outcome {

        @Override
        public CommandEventData event(CommandId id, String command) {
            return new CommandEventData(id.toString(), command, CommandEventStatus.ABANDONED, null, null, null);
        }
    }

    /**
     * A long-running command (a ramp) was stopped before its end. Terminal: being cancelled is an answer, not a
     * failure of the request.
     *
     * @param reason why it was cancelled
     * @param by the command that cancelled it, or null where none did (a delete is not a command, and neither is a
     *     device going offline)
     */
    record Cancelled(CancelReason reason, CommandId by) implements Outcome {

        /**
         * Checks the reason.
         *
         * @throws NullPointerException if the reason is null
         */
        public Cancelled {
            Objects.requireNonNull(reason, "reason");
        }

        @Override
        public CommandEventData event(CommandId id, String command) {
            return CommandEventData.cancelled(id.toString(), command, reason, by == null ? null : by.toString());
        }
    }

    /**
     * A later command replaced the command before it ran: one of the same family on the same resource, as the queues
     * judge it, or (when an executor returns it) one that the service knows stands for a later wish, found before
     * anything was sent to the device.
     *
     * @param into the later command
     */
    record Superseded(CommandId into) implements Executed {

        /**
         * Checks the survivor.
         *
         * @throws NullPointerException if it is null
         */
        public Superseded {
            Objects.requireNonNull(into, "into");
        }

        @Override
        public Optional<CommandId> survivor() {
            return Optional.of(into);
        }

        @Override
        public Outcome redirected(CommandId survivor) {
            return new Superseded(survivor);
        }

        @Override
        public CommandEventData event(CommandId id, String command) {
            return new CommandEventData(id.toString(), command, CommandEventStatus.SUPERSEDED, into.toString(),
                null, null);
        }
    }

    /**
     * The command was folded into the adjacent later one.
     *
     * @param into the command it was folded into
     */
    record Merged(CommandId into) implements Outcome {

        /**
         * Checks the survivor.
         *
         * @throws NullPointerException if it is null
         */
        public Merged {
            Objects.requireNonNull(into, "into");
        }

        @Override
        public Optional<CommandId> survivor() {
            return Optional.of(into);
        }

        @Override
        public Outcome redirected(CommandId survivor) {
            return new Merged(survivor);
        }

        @Override
        public CommandEventData event(CommandId id, String command) {
            return new CommandEventData(id.toString(), command, CommandEventStatus.MERGED, into.toString(),
                null, null);
        }
    }
}
