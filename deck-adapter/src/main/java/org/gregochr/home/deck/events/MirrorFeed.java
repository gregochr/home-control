package org.gregochr.home.deck.events;

import java.net.URI;
import java.util.HashSet;
import java.util.Set;

import org.gregochr.home.platform.client.follow.FollowedStream;
import org.gregochr.home.platform.client.follow.StreamEvent;
import org.gregochr.home.platform.client.follow.StreamHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The deck's half of a followed stream: it fills one service's {@link Mirror} from the events the follower hands over
 * in order. A snapshot replaces the whole mirror. Each event is applied under the mirror's lock, which is only ever
 * taken inside the follower's ordering lock; the listener is told afterwards, outside both. Nothing here logs a
 * payload.
 */
public final class MirrorFeed implements StreamHandler {

    /** What an event did to the mirror. */
    enum Applied {
        /** A snapshot replaced the mirror. */
        SNAPSHOT(true),
        /** A state event changed one view. */
        STATE(true),
        /** A command outcome became the failure candidate. */
        COMMAND(true),
        /** An event the adapter has no use for, such as an occurrence, or a path it does not keep. */
        IGNORED(false);

        private final boolean announces;

        Applied(boolean announces) {
            this.announces = announces;
        }

        boolean announces() {
            return announces;
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger(MirrorFeed.class);
    private static final int MAX_LOGGED = 2_000;

    private final Mirror mirror;
    private final String clientId;
    private final EnvelopeDecoder decoder;
    /** Guarded by the mirror's lock. */
    private final Set<String> loggedThisEpoch = new HashSet<>();

    /**
     * Creates the feed of a mirror.
     *
     * @param mirror the mirror it fills
     * @param clientId the {@code X-Client-Id} of the deck's buttons: only that client's failed commands are kept
     */
    public MirrorFeed(Mirror mirror, String clientId) {
        this.mirror = mirror;
        this.clientId = clientId;
        this.decoder = new EnvelopeDecoder(mirror.service());
    }

    /**
     * The stream the adapter follows for a service, with the names its threads and liveness check go by.
     *
     * @param service the service
     * @param eventsUri its {@code /v1/events} URI
     * @return the stream
     */
    public static FollowedStream stream(ServiceName service, URI eventsUri) {
        String name = service.wire();
        return new FollowedStream(name, eventsUri, "deck_adapter", "deck-events-" + name, "deck-http-" + name + "-",
            "deck-events-" + name);
    }

    @Override
    public Runnable handle(StreamEvent event) {
        return apply(decoder.decode(event)).announces() ? mirror::announce : NOTHING;
    }

    /** Applies one decoded event. The caller sees to the order. */
    Applied apply(Envelope envelope) {
        return mirror.locked(() -> switch (envelope) {
            case Envelope.Snapshot snapshot -> snapshot(snapshot);
            case Envelope.Change change -> change(change);
            case Envelope.CommandEvent command -> command(command);
            case Envelope.Other other -> Applied.IGNORED;
        });
    }

    private Applied snapshot(Envelope.Snapshot snapshot) {
        String previous = mirror.epoch();
        if (previous != null && !previous.equals(snapshot.epoch())) {
            loggedThisEpoch.clear();
        }
        int dropped = mirror.replace(snapshot.epoch(), snapshot.views());
        snapshot.unexpected().forEach(this::unexpectedShape);
        if (dropped > 0) {
            capacityReached();
        }
        return Applied.SNAPSHOT;
    }

    private Applied change(Envelope.Change change) {
        if (change.view() == null) {
            return Applied.IGNORED;
        }
        if (change.unexpectedShape()) {
            unexpectedShape(change.path());
        }
        if (!mirror.put(change.path(), change.view())) {
            capacityReached();
            return Applied.IGNORED;
        }
        return Applied.STATE;
    }

    private Applied command(Envelope.CommandEvent command) {
        CommandOutcome outcome = command.outcome();
        // Only the deck's own commands count: another client's failure (CineLight's, say) is not the deck's to show.
        boolean mine = clientId.equals(outcome.clientId());
        if (mine && ("failed".equals(outcome.status()) || "dropped_stale".equals(outcome.status()))) {
            mirror.failure(outcome);
            return Applied.COMMAND;
        }
        return Applied.IGNORED;
    }

    private void unexpectedShape(String path) {
        if (loggedThisEpoch.size() < MAX_LOGGED && loggedThisEpoch.add("shape:" + path)) {
            LOG.warn("The {} service sent an unexpected shape for {}; its view is unknown", mirror.service().wire(),
                path);
        }
    }

    private void capacityReached() {
        if (loggedThisEpoch.add("capacity")) {
            LOG.warn("The {} mirror is full; some resources were not kept", mirror.service().wire());
        }
    }
}
