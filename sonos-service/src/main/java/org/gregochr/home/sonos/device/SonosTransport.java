package org.gregochr.home.sonos.device;

import java.time.Instant;
import java.util.List;

/**
 * Everything the service needs from the speakers. Every call takes the moment it must be over and returns a
 * {@link CallResult}: none throws for a device failure.
 *
 * <p>It grows with the steps: each method lands in the step that first implements it (4a: the single calls;
 * 4b: topology, status, listeners and refresh; 4d: grouping and plays).
 */
public interface SonosTransport {

    /**
     * Reads the household's zone group state from one player.
     *
     * @param from the player to ask
     * @param deadline when the call must be over
     * @return the topology
     */
    CallResult<Topology> readTopology(PlayerId from, Instant deadline);

    /**
     * Asks what the player's transport is doing.
     *
     * @param player the player, normally a group's coordinator
     * @param deadline when the call must be over
     * @return the transport state
     */
    CallResult<TransportState> transportInfo(PlayerId player, Instant deadline);

    /**
     * Starts playing what is loaded.
     *
     * @param coordinator the group's coordinator
     * @param deadline when the call must be over
     * @return nothing, or why it failed
     */
    CallResult<Void> play(PlayerId coordinator, Instant deadline);

    /**
     * Pauses.
     *
     * @param coordinator the group's coordinator
     * @param deadline when the call must be over
     * @return nothing, or why it failed
     */
    CallResult<Void> pause(PlayerId coordinator, Instant deadline);

    /**
     * Skips to the next track.
     *
     * @param coordinator the group's coordinator
     * @param deadline when the call must be over
     * @return nothing, or why it failed
     */
    CallResult<Void> next(PlayerId coordinator, Instant deadline);

    /**
     * Skips to the previous track.
     *
     * @param coordinator the group's coordinator
     * @param deadline when the call must be over
     * @return nothing, or why it failed
     */
    CallResult<Void> previous(PlayerId coordinator, Instant deadline);

    /**
     * Reads a player's own volume.
     *
     * @param player the player
     * @param deadline when the call must be over
     * @return the volume, 0 to 100
     */
    CallResult<Integer> volume(PlayerId player, Instant deadline);

    /**
     * Sets a player's own volume.
     *
     * @param player the player
     * @param volume 0 to 100
     * @param deadline when the call must be over
     * @return nothing, or why it failed
     */
    CallResult<Void> setVolume(PlayerId player, int volume, Instant deadline);

    /**
     * Browses the favourites, page by page, until every one is read (at most 500).
     *
     * @param from the player to ask
     * @param deadline when the call must be over
     * @return the favourites
     */
    CallResult<List<Favourite>> favourites(PlayerId from, Instant deadline);
}
