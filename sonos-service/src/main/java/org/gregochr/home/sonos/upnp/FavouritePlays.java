package org.gregochr.home.sonos.upnp;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.FavouriteRouting;
import org.gregochr.home.sonos.device.PlayerId;

/**
 * Plays a favourite on a coordinator (docs/STEP-4.md, "Favourites"). It browses {@code FV:2} again, never trusting
 * a cache, and finds the favourite by its hashed id, so a rename in the Sonos app does not break a pinned alias.
 * Then it follows the favourite's {@link FavouriteRouting route}: a direct URI is loaded and played; a queued one is
 * appended to the queue, the queue is loaded, the added track is sought, and it is played. The queue is not wiped
 * and the play mode is not changed. A route of {@code None} sends nothing, so an empty URI never reaches a speaker.
 */
final class FavouritePlays {

    private final SonosCalls calls;

    FavouritePlays(SonosCalls calls) {
        this.calls = calls;
    }

    CallResult<FavouritePlay> play(PlayerId coordinator, String favouriteId, Instant deadline) {
        CallResult<List<Favourite>> browse = calls.favourites(coordinator, deadline);
        if (!(browse instanceof CallResult.Ok<List<Favourite>> ok)) {
            return ((CallResult.Failure<List<Favourite>>) browse).retype();
        }
        Optional<Favourite> found = ok.value().stream()
            .filter(favourite -> FavouriteIds.of(favourite.id()).equals(favouriteId)).findFirst();
        if (found.isEmpty()) {
            return new CallResult.Ok<>(new FavouritePlay(FavouritePlay.Kind.GONE, null));
        }
        return switch (FavouriteRouting.of(found.get())) {
            case FavouriteRouting.Route.Direct direct -> direct(coordinator, direct, deadline);
            case FavouriteRouting.Route.Queued queued -> queued(coordinator, queued, deadline);
            case FavouriteRouting.Route.None _ ->
                new CallResult.Ok<>(new FavouritePlay(FavouritePlay.Kind.NO_PLAYABLE_URI, null));
        };
    }

    private CallResult<FavouritePlay> direct(PlayerId coordinator, FavouriteRouting.Route.Direct route,
                                             Instant deadline) {
        return calls.setUri(coordinator, route.uri(), metadataOf(route.metadata()), deadline)
            .flatMap(loaded -> calls.play(coordinator, deadline))
            .map(started -> FavouritePlay.played(route.uri()));
    }

    private CallResult<FavouritePlay> queued(PlayerId coordinator, FavouriteRouting.Route.Queued route,
                                             Instant deadline) {
        String queue = "x-rincon-queue:" + coordinator.uuid() + "#0";
        return calls.addToQueue(coordinator, route.uri(), metadataOf(route.metadata()), deadline)
            .flatMap(track -> calls.setUri(coordinator, queue, "", deadline)
                .flatMap(loaded -> calls.seek(coordinator, track, deadline)))
            .flatMap(sought -> calls.play(coordinator, deadline))
            .map(started -> FavouritePlay.played(queue));
    }

    private static String metadataOf(String metadata) {
        return metadata == null ? "" : metadata;
    }
}
