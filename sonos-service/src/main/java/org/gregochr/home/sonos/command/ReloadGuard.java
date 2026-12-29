package org.gregochr.home.sonos.command;

import java.util.Optional;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteRouting;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayUris;

/** What a reload requires of what the speaker and the browse say. */
final class ReloadGuard {

    private ReloadGuard() {
    }

    /**
     * What to load: for the relay the favourite as listed now, if its address is still the one learned; for the
     * station the copy kept from when the relay took the room, which a deleted or edited favourite does not change.
     */
    static Optional<Favourite> favourite(ReloadSpec spec, Optional<Favourite> listed) {
        ReloadSpec.Target target = spec.favourite();
        if (!spec.move().relayed() && target.copy() != null) {
            return Optional.of(target.copy());
        }
        return listed.filter(found -> FavouriteRouting.of(found) instanceof FavouriteRouting.Route.Direct)
            .filter(found -> target.uri() == null || found.uri().equals(target.uri()));
    }

    /**
     * Whether a reload has been overtaken since it was decided on, so that it sends nothing more: the player leads no
     * group now, or a room of the group has been commanded or regrouped. It waits for nothing and takes no lock.
     */
    static boolean overtaken(ReloadSpec spec, SonosTransport transport) {
        boolean coordinates = transport.topology().flatMap(topology -> topology.groupOf(spec.coordinator()))
            .filter(found -> spec.coordinator().equals(found.coordinator())).isPresent();
        return !coordinates || !spec.unchanged().getAsBoolean();
    }

    /**
     * Why the speaker's own answer forbids the reload, or empty if it does not: the room no longer holds what it is
     * moved from, or is not in a state the move may find.
     */
    static Optional<ReloadSpec.Result> refusal(ReloadSpec spec, Playing now) {
        ReloadSpec.Move move = spec.move();
        TransportState state = now.transport();
        Optional<ReloadSpec.Result> own = ownConditions(move, now);
        if (own.isPresent()) {
            return own;
        }
        if (!loaded(spec, now)) {
            return Optional.of(ReloadSpec.Result.MOVED_ON);
        }
        // Found playing or paused: it needs nothing, and a later stop is someone's own. One that plays the favourite
        // itself is such, whatever the move was to do.
        if (!move.relayed() && needsNothing(move, now)) {
            return Optional.of(ReloadSpec.Result.HEARD);
        }
        if (move.resume() && state == TransportState.PAUSED) {
            return Optional.of(ReloadSpec.Result.MOVED_ON);
        }
        return move.from().contains(state) ? Optional.empty() : Optional.of(ReloadSpec.Result.SKIPPED);
    }

    /** Whether a way back finds the room sounding or paused, with nothing left to do for it. */
    private static boolean needsNothing(ReloadSpec.Move move, Playing now) {
        TransportState state = now.transport();
        boolean seen = state == TransportState.PLAYING || state == TransportState.PAUSED;
        return seen && (!move.from().contains(state) || move.resume() && state == TransportState.PLAYING
            && RelayUris.favouriteId(now.mediaUri()).isEmpty());
    }

    /** What the move itself asks of the answer: the one address it may find there, and whether it is still wanted. */
    private static Optional<ReloadSpec.Result> ownConditions(ReloadSpec.Move move, Playing now) {
        // An answer that shows no address says nothing: it is asked again.
        if (move.only() != null && now.mediaUri() == null || move.still() != null && !move.still().getAsBoolean()) {
            return Optional.of(ReloadSpec.Result.SKIPPED);
        }
        return move.only() != null && !RelayUris.sameMedia(move.only(), now.mediaUri())
            ? Optional.of(ReloadSpec.Result.MOVED_ON) : Optional.empty();
    }

    /** Whether the speaker is still loaded with what the reload moves it from. */
    private static boolean loaded(ReloadSpec spec, Playing now) {
        if (spec.move().relayed()) {
            return RelayUris.sameMedia(spec.favourite().uri(), now.mediaUri());
        }
        return RelayUris.key(now.mediaUri()).filter(spec.favourite().key()::equals).isPresent()
            || spec.move().resume() && RelayUris.sameMedia(spec.favourite().uri(), now.mediaUri());
    }
}
