package org.gregochr.home.sonos.upnp.link;

import java.util.function.Supplier;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.RelaySource;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.StreamTarget;
import org.gregochr.home.sonos.upnp.SonosCalls;

/** The plays of {@link LinkedTransport}: favourites, streams and items, each result fed to the player's health. */
abstract class LinkedPlays implements SonosTransport {

    final SonosCalls calls;

    LinkedPlays(SonosCalls calls) {
        this.calls = calls;
    }

    /** Makes a call to a player, notes what it came to, and gives it back. */
    abstract <T> CallResult<T> tracked(PlayerId player, Supplier<CallResult<T>> call);

    @Override
    public CallResult<FavouritePlay> playFavourite(PlayerId coordinator, String favouriteId, Deadlines deadlines) {
        return tracked(coordinator, () -> calls.playFavourite(coordinator, favouriteId, deadlines));
    }

    @Override
    public CallResult<FavouritePlay> playFavourite(PlayerId coordinator, String favouriteId, RelaySource relay,
                                                   Deadlines deadlines) {
        return tracked(coordinator, () -> calls.playFavourite(coordinator, favouriteId, relay, deadlines));
    }

    @Override
    public CallResult<FavouritePlay> playStation(PlayerId coordinator, Favourite station, RelaySource relay,
                                                 Deadlines deadlines) {
        return tracked(coordinator, () -> calls.playStation(coordinator, station, relay, deadlines));
    }

    @Override
    public CallResult<Void> playStream(PlayerId coordinator, StreamTarget stream, Deadlines deadlines) {
        return tracked(coordinator, () -> calls.playStream(coordinator, stream, deadlines));
    }

    @Override
    public CallResult<Void> playItem(PlayerId coordinator, ItemTarget target, Deadlines addDeadlines,
                                     Deadlines deadlines) {
        return tracked(coordinator, () -> calls.playItem(coordinator, target, addDeadlines, deadlines));
    }
}
