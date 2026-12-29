package org.gregochr.home.sonos.command;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.room.LoadRecords;
import org.gregochr.home.sonos.room.RoomStates;

/** The notes of one play's loads, each from just before it is sent to its outcome. */
final class PlayLoad {

    private final RoomStates states;
    private final Favourite station;
    /** The address the speaker is given when the relay has no part, or null if none is known. */
    private final String own;
    private LoadRecords.Writing writing;

    PlayLoad(RoomStates states, Favourite station, String own) {
        this.states = states;
        this.station = station;
        this.own = own;
    }

    /** The load is about to be sent with the relay's address. */
    void sending(PlayerId coordinator, String relayUri) {
        writing = states.loads().writing(coordinator, station, relayUri);
    }

    /** The load is about to be sent to the speaker as it is. */
    void sendingDirect(PlayerId coordinator) {
        sending(coordinator, own);
    }

    /**
     * The address itself is about to be sent after the relay's, or in its place.
     *
     * @param address the favourite's own
     * @param nothing whether the relay's address was not loaded
     */
    void instead(String address, boolean nothing) {
        if (nothing) {
            writing.nothingLoaded();
        }
        writing.alsoSending(address);
    }

    /**
     * Keeps the last note, or takes it away if the outcome says the speaker was not loaded with its address.
     *
     * @param never whether it failed before anything was sent to load
     */
    void ended(CallResult<FavouritePlay> result, boolean never) {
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
        boolean taken = nothing && writing.nothingLoaded();
        if (!nothing) {
            writing.loaded();
        }
        // What state says may have changed with no report from a speaker.
        if (station != null || taken) {
            states.republish();
        }
    }
}
