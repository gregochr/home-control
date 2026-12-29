package org.gregochr.home.sonos.upnp;

import java.util.List;
import java.util.Optional;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.FavouriteRouting;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.RelaySource;
import org.gregochr.home.sonos.device.StreamTarget;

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

    CallResult<FavouritePlay> play(PlayerId coordinator, String favouriteId, Deadlines deadlines) {
        return play(coordinator, favouriteId, null, deadlines);
    }

    CallResult<FavouritePlay> play(PlayerId coordinator, String favouriteId, RelaySource relay, Deadlines deadlines) {
        CallResult<List<Favourite>> browse = calls.favourites(coordinator, deadlines);
        if (!(browse instanceof CallResult.Ok<List<Favourite>> ok)) {
            return ((CallResult.Failure<List<Favourite>>) browse).retype();
        }
        Optional<Favourite> found = ok.value().stream()
            .filter(favourite -> FavouriteIds.of(favourite.id()).equals(favouriteId)).findFirst();
        if (found.isEmpty()) {
            return new CallResult.Ok<>(new FavouritePlay(FavouritePlay.Kind.GONE, null));
        }
        return play(coordinator, found.get(), relay, deadlines);
    }

    /** Plays a favourite already in hand, or a station, by its route. */
    CallResult<FavouritePlay> play(PlayerId coordinator, Favourite favourite, RelaySource relay, Deadlines deadlines) {
        FavouriteRouting.Route route = FavouriteRouting.of(favourite);
        boolean throughRelay = relay != null && route instanceof FavouriteRouting.Route.Direct direct
            && relay.favouriteUri().equals(direct.uri());
        if (relay != null && !throughRelay) {
            relay.missed().accept(null);
        }
        return switch (route) {
            case FavouriteRouting.Route.Direct direct -> throughRelay
                ? relayed(coordinator, favourite, direct, relay, deadlines)
                : direct(coordinator, favourite, direct, deadlines);
            case FavouriteRouting.Route.Queued queued -> queued(coordinator, queued, deadlines);
            case FavouriteRouting.Route.None _ ->
                new CallResult.Ok<>(new FavouritePlay(FavouritePlay.Kind.NO_PLAYABLE_URI, null));
        };
    }

    CallResult<Void> load(PlayerId coordinator, Favourite favourite, String relayUri, boolean play,
                          Deadlines deadlines) {
        if (!(FavouriteRouting.of(favourite) instanceof FavouriteRouting.Route.Direct direct)) {
            throw new IllegalArgumentException("Only a favourite that is played directly is loaded");
        }
        String uri = relayUri == null ? direct.uri() : relayUri;
        String metadata = relayUri == null ? metadataOf(favourite, direct.metadata())
            : DidlWriter.relay(favourite.title(), favourite.artUri(), relayUri);
        CallResult<Void> loaded = calls.setUri(coordinator, uri, metadata, deadlines.next());
        return play ? loaded.flatMap(done -> calls.play(coordinator, deadlines.next())) : loaded;
    }

    /** A play through the relay that fails at either call is played directly once, in the same command. */
    private CallResult<FavouritePlay> relayed(PlayerId coordinator, Favourite favourite,
                                              FavouriteRouting.Route.Direct direct, RelaySource relay,
                                              Deadlines deadlines) {
        CallResult<Void> started = load(coordinator, favourite, relay.relayUri(), true, deadlines);
        if (!(started instanceof CallResult.Failure<Void> failure)) {
            return new CallResult.Ok<>(
                new FavouritePlay(FavouritePlay.Kind.PLAYED, relay.favouriteUri(), favourite, false));
        }
        relay.missed().accept(failure);
        return direct(coordinator, favourite, direct, deadlines)
            .map(played -> new FavouritePlay(played.kind(), played.uri(), null, true));
    }

    CallResult<Void> stream(PlayerId coordinator, StreamTarget stream, Deadlines deadlines) {
        return calls.setUri(coordinator, stream.uri(), DidlWriter.stream(stream), deadlines.next())
            .flatMap(loaded -> calls.play(coordinator, deadlines.next()));
    }

    private CallResult<FavouritePlay> direct(PlayerId coordinator, Favourite favourite,
                                             FavouriteRouting.Route.Direct route, Deadlines deadlines) {
        return calls.setUri(coordinator, route.uri(), metadataOf(favourite, route.metadata()), deadlines.next())
            .flatMap(loaded -> calls.play(coordinator, deadlines.next()))
            .map(started -> FavouritePlay.played(route.uri()));
    }

    private CallResult<FavouritePlay> queued(PlayerId coordinator, FavouriteRouting.Route.Queued route,
                                             Deadlines deadlines) {
        String queue = "x-rincon-queue:" + coordinator.uuid() + "#0";
        return calls.addToQueue(coordinator, route.uri(), metadataOf(route.metadata()), deadlines.next())
            .flatMap(track -> calls.setUri(coordinator, queue, "", deadlines.next())
                .flatMap(loaded -> calls.seek(coordinator, track, deadlines.next())))
            .flatMap(sought -> calls.play(coordinator, deadlines.next()))
            .map(started -> FavouritePlay.played(route.uri()));
    }

    /** A station has no metadata of its own: it is written here, with the title and picture it was given. */
    private static String metadataOf(Favourite favourite, String metadata) {
        return GlobalPlayer.isStation(favourite)
            ? DidlWriter.item(GlobalPlayer.entry(favourite), favourite.title(), favourite.artUri())
            : metadataOf(metadata);
    }

    private static String metadataOf(String metadata) {
        return metadata == null ? "" : metadata;
    }
}
