package org.gregochr.home.sonos.device;

import java.util.List;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * The single calls on a speaker (step 4a). Every call takes the moment it must be over and returns a
 * {@link CallResult}: none throws for a device failure.
 *
 * <p>{@code SonosTransport} adds what the link provides on top of these (4b: topology, status, listeners and
 * refresh); 4d adds grouping and plays.
 */
public interface DeviceCalls {

    /**
     * Reads the household's zone group state from one player.
     *
     * @param from the player to ask
     * @param deadline when the call must be over
     * @return the topology
     */
    CallResult<Topology> readTopology(PlayerId from, Deadline deadline);

    /**
     * Asks what the player's transport is doing.
     *
     * @param player the player, normally a group's coordinator
     * @param deadline when the call must be over
     * @return the transport state
     */
    CallResult<TransportState> transportInfo(PlayerId player, Deadline deadline);

    /**
     * Starts playing what is loaded.
     *
     * @param coordinator the group's coordinator
     * @param deadline when the call must be over
     * @return nothing, or why it failed
     */
    CallResult<Void> play(PlayerId coordinator, Deadline deadline);

    /**
     * Pauses.
     *
     * @param coordinator the group's coordinator
     * @param deadline when the call must be over
     * @return nothing, or why it failed
     */
    CallResult<Void> pause(PlayerId coordinator, Deadline deadline);

    /**
     * Skips to the next track.
     *
     * @param coordinator the group's coordinator
     * @param deadline when the call must be over
     * @return nothing, or why it failed
     */
    CallResult<Void> next(PlayerId coordinator, Deadline deadline);

    /**
     * Skips to the previous track.
     *
     * @param coordinator the group's coordinator
     * @param deadline when the call must be over
     * @return nothing, or why it failed
     */
    CallResult<Void> previous(PlayerId coordinator, Deadline deadline);

    /**
     * Reads a player's own volume.
     *
     * @param player the player
     * @param deadline when the call must be over
     * @return the volume, 0 to 100
     */
    CallResult<Integer> volume(PlayerId player, Deadline deadline);

    /**
     * Sets a player's own volume.
     *
     * @param player the player
     * @param volume 0 to 100
     * @param deadline when the call must be over
     * @return nothing, or why it failed
     */
    CallResult<Void> setVolume(PlayerId player, int volume, Deadline deadline);

    /**
     * Reads whether a player's own output is muted.
     *
     * @param player the player
     * @param deadline when the call must be over
     * @return true if muted
     */
    CallResult<Boolean> mute(PlayerId player, Deadline deadline);

    /**
     * Mutes or unmutes a player's own output ({@code SetMute}, channel Master).
     *
     * @param player the player
     * @param muted true to mute
     * @param deadline when the call must be over
     * @return nothing, or why it failed (at {@link Step#SET_MUTE})
     */
    CallResult<Void> setMute(PlayerId player, boolean muted, Deadline deadline);

    /**
     * Browses the favourites, page by page, until every one is read (at most 500).
     *
     * @param from the player to ask
     * @param deadline when the call must be over
     * @return the favourites
     */
    CallResult<List<Favourite>> favourites(PlayerId from, Deadline deadline);

    /**
     * Reads the model name from the player's device description.
     *
     * @param player the player
     * @param deadline when the call must be over
     * @return the model name, such as the speaker's product name
     */
    CallResult<String> model(PlayerId player, Deadline deadline);

    /**
     * Joins a player to another's group: {@code SetAVTransportURI x-rincon:<coordinator>} sent to the joiner.
     *
     * @param player the player that joins
     * @param coordinator the coordinator of the group it joins
     * @param deadline when the call must be over
     * @return nothing, or why it failed (at {@link Step#JOIN})
     */
    CallResult<Void> join(PlayerId player, PlayerId coordinator, Deadline deadline);

    /**
     * Takes a player out of its group: {@code BecomeCoordinatorOfStandaloneGroup} sent to the leaver.
     *
     * @param player the player that leaves
     * @param deadline when the call must be over
     * @return nothing, or why it failed (at {@link Step#LEAVE})
     */
    CallResult<Void> leave(PlayerId player, Deadline deadline);

    /**
     * Plays a favourite on a coordinator: browses {@code FV:2} again, finds the favourite by its hashed id, and
     * plays it by its route ({@link FavouriteRouting}). Nothing is cached, and an empty URI is never sent.
     *
     * @param coordinator the group's coordinator
     * @param favouriteId the favourite's hashed id ({@link FavouriteIds})
     * @param deadlines gives each device call of the sequence its own deadline, just before the call
     * @return what came of it, or why a call failed
     */
    CallResult<FavouritePlay> playFavourite(PlayerId coordinator, String favouriteId, Deadlines deadlines);

    /**
     * Plays a stream on a coordinator: {@code SetAVTransportURI} with DIDL metadata, then {@code Play}.
     *
     * @param coordinator the group's coordinator
     * @param stream the stream
     * @param deadlines gives each device call of the sequence its own deadline, just before the call
     * @return nothing, or why a call failed
     */
    CallResult<Void> playStream(PlayerId coordinator, StreamTarget stream, Deadlines deadlines);

    /**
     * Plays a music service's item on a coordinator, replacing its queue: adds the item at the end of the queue, loads
     * the queue, sets the shuffle if the target asks, seeks to the first track added (a random one of them with shuffle
     * on), plays, and then removes the tracks that were there before. A refused or unreadable answer to the shuffle
     * calls, and a failure to remove the old tracks, are logged and are not failures of the play.
     *
     * @param coordinator the group's coordinator
     * @param target the item
     * @param addDeadlines gives the adding its deadline, which may be later than another call's ({@link
     *     ItemTarget#ADD_LIMIT})
     * @param deadlines gives each other device call its own deadline, just before the call
     * @return nothing, or why a call failed
     */
    CallResult<Void> playItem(PlayerId coordinator, ItemTarget target, Deadlines addDeadlines, Deadlines deadlines);

    /**
     * As {@link #playFavourite}, but gives the speaker the relay address if the favourite still has the URI its station
     * was learned from and is played directly; otherwise it is played as usual.
     *
     * @param coordinator the group's coordinator
     * @param favouriteId the favourite's hashed id
     * @param relay where the relay is
     * @param deadlines gives each device call of the sequence its own deadline
     * @return what came of it, saying whether the relay address was given
     */
    CallResult<FavouritePlay> playFavourite(PlayerId coordinator, String favouriteId, RelaySource relay,
                                            Deadlines deadlines);

    /**
     * Plays a station by its number: loads it, with no browse, and plays it, through the relay if one is given. A play
     * through the relay that fails is made directly once, as a favourite's is.
     *
     * @param coordinator the group's coordinator
     * @param station the station ({@link GlobalPlayer#station})
     * @param relay where the relay is, or null to play directly
     * @param deadlines gives each device call of the sequence its own deadline
     * @return what came of it, or why a call failed
     */
    CallResult<FavouritePlay> playStation(PlayerId coordinator, Favourite station, RelaySource relay,
                                          Deadlines deadlines);

    /**
     * Loads a favourite that has just been browsed, as itself or through the relay, and plays it if asked.
     *
     * @param coordinator the group's coordinator
     * @param favourite the favourite, played directly (its route is direct)
     * @param relayUri the relay address to give the speaker, or null for the favourite's own
     * @param play whether to start playing once loaded
     * @param deadlines gives each device call its own deadline
     * @return nothing, or why a call failed
     */
    CallResult<Void> load(PlayerId coordinator, Favourite favourite, String relayUri, boolean play,
                          Deadlines deadlines);

    /**
     * Reads what a coordinator is doing: its transport state, media URI and current track URI, in one read.
     *
     * @param coordinator the group's coordinator
     * @param deadlines gives each device call its own deadline
     * @return what it is doing, or why a call failed
     */
    CallResult<Playing> playing(PlayerId coordinator, Deadlines deadlines);

    /**
     * Empties a coordinator of what it is loaded with, sending no Play: for a relay address nothing stands behind.
     *
     * @param coordinator the group's coordinator
     * @param deadline when the call must be over
     * @return nothing, or why it failed
     */
    CallResult<Void> clear(PlayerId coordinator, Deadline deadline);
}
