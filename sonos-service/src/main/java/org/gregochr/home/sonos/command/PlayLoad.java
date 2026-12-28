package org.gregochr.home.sonos.command;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.room.LoadRecords;
import org.gregochr.home.sonos.room.RoomStates;

/** The record of one play's load, from just before it is sent to its outcome. */
final class PlayLoad {

    private final RoomStates states;
    private final Favourite station;
    private LoadRecords.Writing writing;

    PlayLoad(RoomStates states, Favourite station) {
        this.states = states;
        this.station = station;
    }

    /** The load is about to be sent, with this address if it is a station by its number. */
    void sending(PlayerId coordinator, String address) {
        writing = states.loads().writing(coordinator, station, station == null ? null : address);
    }

    /** The speaker was given this address after all. */
    void addressed(String address) {
        writing.addressed(address);
    }

    /**
     * Keeps the record, or takes it back if the outcome says the speaker holds what it held.
     *
     * @param never whether it failed before anything was sent to load
     */
    void ended(PlayerId coordinator, CallResult<FavouritePlay> result, boolean never) {
        if (writing == null) {
            return;
        }
        boolean nothing = switch (result) {
            case CallResult.Ok<FavouritePlay> ok -> ok.value().kind() != FavouritePlay.Kind.PLAYED;
            // The queue's add leaves what plays playing, though later steps of a queued play do not.
            case CallResult.Failure<FavouritePlay> failure -> never || failure.step() == Step.ADD_TO_QUEUE;
            // Thrown before it came to anything: the load may be out.
            case null -> false;
        };
        boolean back = nothing && writing.nothingLoaded();
        if (!nothing) {
            writing.loaded();
        }
        // What state says of a station may have changed with no report from a speaker; other plays say their own.
        if (station != null || back) {
            states.stationLoad(coordinator, !nothing && station != null);
        }
    }
}
