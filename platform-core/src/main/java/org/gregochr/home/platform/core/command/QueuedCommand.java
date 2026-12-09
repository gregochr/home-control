package org.gregochr.home.platform.core.command;

import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * An accepted command, waiting in or running from a resource's queue.
 *
 * @param spec what the command is
 * @param id its identity
 * @param resource the resource it acts on
 * @param enqueuedAt when it was accepted, as a wall-clock timestamp for people (a merged command keeps the earlier
 *     time)
 * @param clientId the caller, from {@code X-Client-Id}
 * @param sequence the household-wide acceptance sequence, taken inside the accepting queue's lock in the same
 *     critical section that inserts the command; 0 until the command is accepted
 * @param enqueuedTick when it was accepted, on the queue's monotonic ticker (nanoseconds), taken in that same
 *     critical section; it is what staleness and liveness are measured from, so a step of the wall clock changes
 *     neither (a merged command keeps the earlier tick); meaningless until the command is accepted
 * @param settlement the command's once-only settlement marker, shared by every copy of it (accepting and merging
 *     copy a command, but keep its marker); it takes no part in equality
 */
public record QueuedCommand(CommandSpec spec, CommandId id, ResourceId resource, Instant enqueuedAt,
        String clientId, long sequence, long enqueuedTick, Settlement settlement) {

    /**
     * The mark that a command has been given its final outcome. Whoever claims it first settles the command; every
     * later claim loses, whatever the outcome history still holds. Equal to every other marker, so it never makes
     * two copies of a command differ.
     */
    public static final class Settlement {

        private final AtomicBoolean claimed = new AtomicBoolean();

        /**
         * Claims the right to settle the command.
         *
         * @return true for the first caller only
         */
        boolean claim() {
            return claimed.compareAndSet(false, true);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Settlement;
        }

        @Override
        public int hashCode() {
            return 1;
        }
    }

    /**
     * Checks that nothing is null.
     *
     * @throws NullPointerException if any component is null
     */
    public QueuedCommand {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(enqueuedAt, "enqueuedAt");
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(settlement, "settlement");
    }

    /**
     * Creates a command with a fresh settlement marker.
     *
     * @param spec what the command is
     * @param id its identity
     * @param resource the resource it acts on
     * @param enqueuedAt when it was accepted
     * @param clientId the caller
     * @param sequence the acceptance sequence
     * @param enqueuedTick the tick it was accepted at
     */
    public QueuedCommand(CommandSpec spec, CommandId id, ResourceId resource, Instant enqueuedAt, String clientId,
            long sequence, long enqueuedTick) {
        this(spec, id, resource, enqueuedAt, clientId, sequence, enqueuedTick, new Settlement());
    }

    /**
     * Creates a command with an acceptance sequence and no monotonic tick yet.
     *
     * @param spec what the command is
     * @param id its identity
     * @param resource the resource it acts on
     * @param enqueuedAt when it was accepted
     * @param clientId the caller
     * @param sequence the acceptance sequence
     */
    public QueuedCommand(CommandSpec spec, CommandId id, ResourceId resource, Instant enqueuedAt, String clientId,
            long sequence) {
        this(spec, id, resource, enqueuedAt, clientId, sequence, 0L);
    }

    /**
     * Creates a command that has not been accepted yet, so it has no acceptance sequence.
     *
     * @param spec what the command is
     * @param id its identity
     * @param resource the resource it acts on
     * @param enqueuedAt when it was accepted
     * @param clientId the caller
     */
    public QueuedCommand(CommandSpec spec, CommandId id, ResourceId resource, Instant enqueuedAt, String clientId) {
        this(spec, id, resource, enqueuedAt, clientId, 0L);
    }

    /**
     * Returns this command with its acceptance sequence and the tick it was accepted at.
     *
     * @param accepted the sequence the accepting queue took
     * @param tick the monotonic reading taken in the same critical section
     * @return the numbered command
     */
    QueuedCommand accepted(long accepted, long tick) {
        return new QueuedCommand(spec, id, resource, enqueuedAt, clientId, accepted, tick, settlement);
    }

    /**
     * Tells whether the command has waited too long to start: its {@code staleAfter}, counted from enqueue on the
     * monotonic ticker, has passed (exactly the limit is still fresh).
     *
     * @param nowTick the ticker's reading when it would start
     * @return true if it is stale
     */
    boolean staleAt(long nowTick) {
        return spec.staleAfter().map(limit -> nowTick - enqueuedTick > Ticker.nanos(limit)).orElse(false);
    }

    /**
     * Describes the command as it waits.
     *
     * @return its status
     */
    CommandStatus queuedStatus() {
        return new CommandStatus(id, spec.name(), CommandStatus.Phase.QUEUED, null, clientId, enqueuedAt, null,
            null);
    }
}
