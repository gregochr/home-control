package org.gregochr.home.platform.core.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

import org.gregochr.home.platform.core.state.CancelReason;

/**
 * The ramp commands of one resource that have been accepted and have not installed or ended: first queued, then
 * resolving in their starter (STEP-9 2.3). They are held beside the installed ramp, so a ramp is cancellable from the
 * moment it is accepted. Touched only under the queue's lock.
 */
final class RampPending {

    /** A pending ramp command, and what has been decided for it while it waited. */
    static final class Entry {
        private final QueuedCommand command;
        private CancelReason reason;
        private CommandId by;

        private Entry(QueuedCommand command) {
            this.command = command;
        }

        QueuedCommand command() {
            return command;
        }

        boolean cancelled() {
            return reason != null;
        }

        Outcome.Cancelled outcome() {
            return new Outcome.Cancelled(reason, by);
        }

        /** Marks the command cancelled, unless it already is. */
        void cancel(CancelReason why, CommandId byCommand) {
            if (reason == null) {
                reason = why;
                by = byCommand;
            }
        }
    }

    private final List<Entry> entries = new ArrayList<>();

    void add(QueuedCommand command) {
        entries.add(new Entry(command));
    }

    /** Forgets a command, whichever way it left: installed, ended, superseded. */
    Optional<Entry> remove(QueuedCommand command) {
        Optional<Entry> found = find(command);
        found.ifPresent(entries::remove);
        return found;
    }

    /** What a command that was cancelled while it waited must end as, if it was. */
    Optional<Outcome.Cancelled> cancelledOutcome(QueuedCommand command) {
        return find(command).filter(Entry::cancelled).map(Entry::outcome);
    }

    /** Every command that was cancelled while it waited, with the outcome it must end as. */
    java.util.Map<CommandId, Outcome.Cancelled> cancelledOutcomes() {
        java.util.Map<CommandId, Outcome.Cancelled> marked = new java.util.LinkedHashMap<>();
        entries.stream().filter(Entry::cancelled).forEach(entry -> marked.put(entry.command.id(), entry.outcome()));
        return marked;
    }

    Optional<Entry> find(QueuedCommand command) {
        return entries.stream().filter(entry -> entry.command.id().equals(command.id())).findFirst();
    }

    List<Entry> all() {
        return List.copyOf(entries);
    }

    /** A pending ramp that a re-post of the same key and body is the same as. */
    Optional<CommandId> matching(RampCommand spec) {
        return entries.stream()
            .filter(entry -> !entry.cancelled() && entry.command.spec() instanceof RampCommand ramp
                && ramp.rampKey().equals(spec.rampKey()) && ramp.fingerprint().equals(spec.fingerprint()))
            .map(entry -> entry.command.id()).findFirst();
    }

    /**
     * Marks the pending ramps cancelled.
     *
     * @param reason why
     * @param by the command that cancelled them, or null
     * @param before only those accepted before this sequence, or all if empty
     * @param olderThan only those accepted before this sequence too, if present
     * @return the entries that were marked
     */
    List<Entry> cancel(CancelReason reason, CommandId by, OptionalLong before, OptionalLong olderThan) {
        List<Entry> marked = new ArrayList<>();
        for (Entry entry : entries) {
            if (!entry.cancelled() && accepted(entry, before) && accepted(entry, olderThan)) {
                entry.cancel(reason, by);
                marked.add(entry);
            }
        }
        return marked;
    }

    /** Cancels the pending ramps that a command accepted now overrides. */
    void cancelOverridden(QueuedCommand by) {
        for (Entry entry : entries) {
            RampEffect.overriding(entry.command.spec().family().orElseThrow(), by.spec())
                .ifPresent(reason -> entry.cancel(reason, by.id()));
        }
    }

    /** Marks the pending ramps whose key matches, or all of them if the key is null. */
    List<Entry> cancelKey(String rampKey, CancelReason reason) {
        List<Entry> marked = new ArrayList<>();
        for (Entry entry : entries) {
            if (!entry.cancelled() && (rampKey == null || hasKey(entry, rampKey))) {
                entry.cancel(reason, null);
                marked.add(entry);
            }
        }
        return marked;
    }

    private static boolean accepted(Entry entry, OptionalLong limit) {
        return limit.isEmpty() || entry.command.sequence() < limit.getAsLong();
    }

    private static boolean hasKey(Entry entry, String rampKey) {
        return entry.command.spec() instanceof RampCommand ramp && ramp.rampKey().equals(rampKey);
    }
}
