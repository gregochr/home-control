package org.gregochr.home.sonos.device;

import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * Everything the service needs from the speakers: the single calls of {@link DeviceCalls}, plus what the link adds
 * (STEP-4, "The seam"): the last published topology, status, event listeners and refresh. It grows by step: 4d adds
 * grouping and plays.
 */
public interface SonosTransport extends DeviceCalls {

    /**
     * The last published topology. It never blocks. A successful {@link #readTopology} publishes its answer here,
     * numbered when the read started, unless a read that started later is already held, so after a read this is never
     * older than the read. A caller still takes each decision from one source: a check that follows a direct read
     * reads directly again rather than comparing the read with this.
     *
     * @return the topology, or empty before the first read
     */
    Optional<Topology> topology();

    /**
     * Whether one of a player's own sources is doubted now (ADR-0045): a loss of it is counted and either nothing has
     * made up for it or, though something has, not every listener has taken it in. A cheap look: it takes no lock,
     * never blocks and calls no speaker.
     *
     * @param player the player
     * @param service its transport or its rendering
     * @return true until a counted loss is both made up for and taken in by every listener
     */
    boolean countedLost(PlayerId player, EventService service);

    /**
     * As {@link #countedLost(PlayerId, EventService)}, for what no player owns: the grouping and the favourites.
     *
     * @param service the topology or the content directory
     * @return true until a counted loss is both made up for and taken in by every listener
     */
    boolean countedLost(EventService service);

    /**
     * Browses the favourites on the household's anchor player.
     *
     * @param deadline when the call must be over
     * @return the favourites, or why it failed
     */
    CallResult<List<Favourite>> favourites(Deadline deadline);

    /**
     * Asks for a full read of one service on one player, coalesced: a burst of requests causes at most two reads.
     *
     * @param player the player
     * @param service the service to read
     */
    void refresh(PlayerId player, EventService service);

    /**
     * Says whether a player is reachable. It never blocks.
     *
     * @param player the player
     * @return its status; a player nothing is known about is offline
     */
    PlayerStatus status(PlayerId player);

    /**
     * Says what discovery and eventing know. It never blocks.
     *
     * @return the household's status
     */
    HouseholdStatus household();

    /**
     * Adds a listener for what the speakers do.
     *
     * @param listener the listener
     */
    void addListener(DeviceListener listener);
}
