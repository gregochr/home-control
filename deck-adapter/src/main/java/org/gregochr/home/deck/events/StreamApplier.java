package org.gregochr.home.deck.events;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Applies one service's decoded events to its {@link Mirror} (STEP-5, "Resume, epoch and ordering"). Each event is
 * applied under the mirror's lock with the generation, epoch and {@code seq} checks in the same critical section, so
 * a check and its update can never be split by another connection's late event. The listener is told afterwards,
 * outside the lock.
 *
 * <p>It keeps the run's {@code epoch} (in the mirror), the {@code seq} of the last event applied and the
 * {@code Last-Event-ID} to resume from. A snapshot replaces the whole mirror and is also how an epoch change
 * arrives. Any other event is applied only if its epoch is the current one and its {@code seq} is higher than the
 * last; gaps in {@code seq} are normal and never detected. Nothing here logs a payload.
 */
final class StreamApplier {

    /** What became of one event. */
    enum Result {
        /** A snapshot replaced the mirror. */
        SNAPSHOT(true, false),
        /** A state event changed one view. */
        STATE(true, false),
        /** A command outcome became the failure candidate. */
        COMMAND(true, false),
        /** An event the adapter has no use for, such as an occurrence, or a path it does not keep. */
        IGNORED(false, false),
        /** An event at or below the last applied {@code seq}. */
        DUPLICATE(false, false),
        /** An event from a connection that is no longer the current one. */
        DROPPED(false, false),
        /** The first event of a connection opened without {@code Last-Event-ID} was not a snapshot. */
        NOT_SNAPSHOT_FIRST(false, true),
        /** A non-snapshot event named an epoch other than the current one. */
        EPOCH_MISMATCH(false, true),
        /** An event arrived before any snapshot this process has seen. */
        NO_SNAPSHOT_YET(false, true);

        private final boolean announces;
        private final boolean protocolError;

        Result(boolean announces, boolean protocolError) {
            this.announces = announces;
            this.protocolError = protocolError;
        }

        boolean protocolError() {
            return protocolError;
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger(StreamApplier.class);
    private static final Pattern EVENT_ID = Pattern.compile("[\\x21-\\x7E]{1,128}-[0-9]{1,18}");
    private static final int MAX_LOGGED = 2_000;

    private final ServiceName service;
    private final Mirror mirror;
    private final String clientId;
    private final Set<String> loggedThisEpoch = new HashSet<>();
    private final AtomicInteger epochChanges = new AtomicInteger();
    private final AtomicInteger protocolErrors = new AtomicInteger();
    private volatile String lastEventId;
    private long generation;
    private long lastSeq;
    private boolean resumed;
    private boolean first;

    StreamApplier(ServiceName service, Mirror mirror, String clientId) {
        this.service = service;
        this.mirror = mirror;
        this.clientId = clientId;
    }

    /** The id to send as {@code Last-Event-ID}, or null if the next connection must start from a snapshot. */
    String lastEventId() {
        return lastEventId;
    }

    int epochChanges() {
        return epochChanges.get();
    }

    int protocolErrors() {
        return protocolErrors.get();
    }

    /**
     * Starts a connection: it becomes the current generation, and anything an older one still delivers is dropped.
     *
     * @param resumeFrom whether the connection opens with a {@code Last-Event-ID}
     * @return the connection's generation
     */
    long begin(boolean resumeFrom) {
        return mirror.locked(() -> {
            generation++;
            resumed = resumeFrom;
            first = true;
            return generation;
        });
    }

    /**
     * Records that the connection's sequence broke (a payload that could not be read, or one over the size cap): the
     * {@code Last-Event-ID} is forgotten, so the next connection starts from a snapshot.
     *
     * @param forGeneration the connection that saw the break
     */
    void sequenceBroken(long forGeneration) {
        mirror.locked(() -> {
            if (forGeneration == generation) {
                lastEventId = null;
                protocolErrors.incrementAndGet();
            }
            return null;
        });
    }

    /**
     * Applies one event.
     *
     * @param forGeneration the connection that delivered it
     * @param envelope the decoded event
     * @param id the last {@code id:} seen on the stream, which becomes the {@code Last-Event-ID} if the event applies
     * @return what became of it
     */
    Result apply(long forGeneration, Envelope envelope, String id) {
        return apply(forGeneration, envelope, id, () -> { });
    }

    /**
     * Applies one event, running {@code afterSnapshot} (after the mirror is replaced, before the listener is told)
     * if it was a snapshot, so a listener never hears of a snapshot while the connection still reads as syncing.
     *
     * @param forGeneration the connection that delivered it
     * @param envelope the decoded event
     * @param id the last {@code id:} seen on the stream
     * @param afterSnapshot what to do once a snapshot has been applied
     * @return what became of it
     */
    Result apply(long forGeneration, Envelope envelope, String id, Runnable afterSnapshot) {
        Result result = mirror.locked(() -> applyLocked(forGeneration, envelope, id));
        if (result == Result.SNAPSHOT) {
            afterSnapshot.run();
        }
        if (result.announces) {
            mirror.announce();
        }
        return result;
    }

    private Result applyLocked(long forGeneration, Envelope envelope, String id) {
        if (forGeneration != generation) {
            return Result.DROPPED;
        }
        boolean opening = first;
        first = false;
        if (envelope instanceof Envelope.Snapshot snapshot) {
            return snapshot(snapshot, id);
        }
        Result error = check(opening, envelope);
        if (error != null) {
            lastEventId = null;
            protocolErrors.incrementAndGet();
            return error;
        }
        if (envelope.seq() <= lastSeq) {
            return Result.DUPLICATE;
        }
        lastSeq = envelope.seq();
        lastEventId = valid(id);
        return switch (envelope) {
            case Envelope.Change change -> change(change);
            case Envelope.CommandEvent command -> command(command);
            default -> Result.IGNORED;
        };
    }

    private Result check(boolean opening, Envelope envelope) {
        if (opening && !resumed) {
            return Result.NOT_SNAPSHOT_FIRST;
        }
        String epoch = mirror.epoch();
        if (epoch == null) {
            return Result.NO_SNAPSHOT_YET;
        }
        return epoch.equals(envelope.epoch()) ? null : Result.EPOCH_MISMATCH;
    }

    private Result snapshot(Envelope.Snapshot snapshot, String id) {
        String previous = mirror.epoch();
        if (previous != null && !previous.equals(snapshot.epoch())) {
            epochChanges.incrementAndGet();
            loggedThisEpoch.clear();
        }
        int dropped = mirror.replace(snapshot.epoch(), snapshot.views());
        lastSeq = snapshot.seq();
        lastEventId = valid(id);
        snapshot.unexpected().forEach(this::unexpectedShape);
        if (dropped > 0) {
            capacityReached();
        }
        return Result.SNAPSHOT;
    }

    private Result change(Envelope.Change change) {
        if (change.view() == null) {
            return Result.IGNORED;
        }
        if (change.unexpectedShape()) {
            unexpectedShape(change.path());
        }
        if (!mirror.put(change.path(), change.view())) {
            capacityReached();
            return Result.IGNORED;
        }
        return Result.STATE;
    }

    private Result command(Envelope.CommandEvent command) {
        CommandOutcome outcome = command.outcome();
        // Only the deck's own commands count: another client's failure (CineLight's, say) is not the deck's to show.
        boolean mine = clientId.equals(outcome.clientId());
        if (mine && ("failed".equals(outcome.status()) || "dropped_stale".equals(outcome.status()))) {
            mirror.failure(outcome);
            return Result.COMMAND;
        }
        return Result.IGNORED;
    }

    private void unexpectedShape(String path) {
        if (loggedThisEpoch.size() < MAX_LOGGED && loggedThisEpoch.add("shape:" + path)) {
            LOG.warn("The {} service sent an unexpected shape for {}; its view is unknown", service.wire(), path);
        }
    }

    private void capacityReached() {
        if (loggedThisEpoch.add("capacity")) {
            LOG.warn("The {} mirror is full; some resources were not kept", service.wire());
        }
    }

    private static String valid(String id) {
        return id != null && EVENT_ID.matcher(id).matches() ? id : null;
    }
}
