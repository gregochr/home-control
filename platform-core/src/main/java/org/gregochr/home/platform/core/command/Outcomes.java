package org.gregochr.home.platform.core.command;

/**
 * The outcomes the queues record themselves, as opposed to the ones an executor returns.
 */
final class Outcomes {

    private Outcomes() {
    }

    /** A queued command that waited too long, or was still queued when shutdown dropped it. */
    static Outcome droppedStale() {
        return new Outcome.DroppedStale();
    }

    /** The command that was running when shutdown dropped it; the device may have applied it. */
    static Outcome abandoned() {
        return new Outcome.Abandoned();
    }

    /** A queued command that a later command replaced before it ran. */
    static Outcome superseded(CommandId into) {
        return new Outcome.Superseded(into);
    }

    /** A command that could not even be started, because a hook of its spec threw. */
    static Outcome failedInternally() {
        return new Outcome.Failed(Problems.internal());
    }
}
