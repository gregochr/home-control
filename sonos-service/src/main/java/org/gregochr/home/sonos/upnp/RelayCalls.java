package org.gregochr.home.sonos.upnp;

import java.util.Objects;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.RelaySource;
import org.gregochr.home.sonos.device.TransportState;

/** The calls the radio relay makes, on top of the speaker's ordinary ones. */
interface RelayCalls extends ItemCalls {

    @Override
    default CallResult<FavouritePlay> playFavourite(PlayerId coordinator, String favouriteId, RelaySource relay,
                                                    Deadlines deadlines) {
        return new FavouritePlays(speaker()).play(coordinator, favouriteId, relay, deadlines);
    }

    @Override
    default CallResult<FavouritePlay> playStation(PlayerId coordinator, Favourite station, RelaySource relay,
                                                  Deadlines deadlines) {
        return new FavouritePlays(speaker()).play(coordinator, station, relay, deadlines);
    }

    @Override
    default CallResult<Void> load(PlayerId coordinator, Favourite favourite, String relayUri, boolean play,
                                  Deadlines deadlines) {
        return new FavouritePlays(speaker()).load(coordinator, favourite, relayUri, play, deadlines);
    }

    @Override
    default CallResult<Void> clear(PlayerId coordinator, Deadline deadline) {
        return speaker().setUri(coordinator, "", "", deadline);
    }

    @Override
    default CallResult<Playing> playing(PlayerId coordinator, Deadlines deadlines) {
        // The state last: a pause made while the addresses are read must not be answered with what played before it.
        return speaker().mediaInfo(coordinator, deadlines.next()).flatMap(before ->
            speaker().positionInfo(coordinator, deadlines.next()).flatMap(position ->
                speaker().mediaInfo(coordinator, deadlines.next()).flatMap(after ->
                    transportInfo(coordinator, deadlines.next())
                        .map(state -> paired(state, before, position, after)))));
    }

    private static Playing paired(TransportState state, PlayerReport before, PlayerReport position,
                                  PlayerReport after) {
        boolean steady = Objects.equals(before.avTransportUri(), after.avTransportUri());
        return new Playing(state, steady ? after.avTransportUri() : null,
            steady ? position.currentTrackUri() : null);
    }
}
