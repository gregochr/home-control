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
        if (move.rejoin() != null) {
            return restart(move, state);
        }
        // A paused room was stopped by someone. One still heard may yet run out of audio, so it stays owed.
        if (!loaded(spec, now) || move.resume() && state == TransportState.PAUSED) {
            return Optional.of(ReloadSpec.Result.MOVED_ON);
        }
        // Playing the favourite itself, it needs nothing: a load would only interrupt it.
        if (move.resume() && state == TransportState.PLAYING
                && RelayUris.favouriteId(now.mediaUri()).isEmpty()) {
            return Optional.of(ReloadSpec.Result.SKIPPED);
        }
        return move.from().contains(state) ? Optional.empty() : Optional.of(ReloadSpec.Result.SKIPPED);
    }

    /**
     * A restart after a speaker rejoined its pair ignores what the room holds. One that plays, is about to or is
     * paused is someone's doing, or the speaker's own: it is left alone for good.
     */
    private static Optional<ReloadSpec.Result> restart(ReloadSpec.Move move, TransportState state) {
        if (state == TransportState.PLAYING || state == TransportState.TRANSITIONING
                || state == TransportState.PAUSED) {
            return Optional.of(ReloadSpec.Result.MOVED_ON);
        }
        return move.from().contains(state) ? Optional.empty() : Optional.of(ReloadSpec.Result.SKIPPED);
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
