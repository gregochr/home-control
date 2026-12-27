package org.gregochr.home.sonos.command;

import java.util.Map;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.FavouritePlay;

/** What a play came to: its outcome, and the names its problems carry. */
final class PlayOutcomes {

    private final Runnable refreshFavourites;

    PlayOutcomes(Runnable refreshFavourites) {
        this.refreshFavourites = refreshFavourites;
    }

    Outcome.Executed of(PlaySpec spec, Run run, CallResult<FavouritePlay> result) {
        Map<String, String> context = context(spec, run);
        return switch (result) {
            case CallResult.Failure<FavouritePlay> failure -> DeviceOutcomes.failed(failure, context);
            case CallResult.Ok<FavouritePlay> ok -> switch (ok.value().kind()) {
                case PLAYED -> new Outcome.Succeeded(false, null);
                case GONE -> {
                    refreshFavourites.run();
                    yield DeviceOutcomes.favouriteGone(context);
                }
                case NO_PLAYABLE_URI -> DeviceOutcomes.noPlayableUri(context);
            };
        };
    }

    /** The room, and the favourite or item, that a play's problem names; a stream's problem names the room only. */
    static Map<String, String> context(PlaySpec spec, Run run) {
        return switch (spec) {
            case FavouriteSpec favourite -> Map.of("room", run.room().key().value(), "favourite", favourite.alias());
            case StreamSpec _ -> Map.of("room", run.room().key().value());
            case ItemSpec item -> Map.of("room", run.room().key().value(), "item", item.target().item().key());
        };
    }
}
