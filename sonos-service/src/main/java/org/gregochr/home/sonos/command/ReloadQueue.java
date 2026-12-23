package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Collection;
import java.util.Optional;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.Catalogue;

/**
 * The command queues as the relay needs them. The {@code config} package provides it, since only it, the API and the
 * request's own enqueue path use the queues.
 */
public interface ReloadQueue {

    /**
     * Queues a reload on a coordinator's room.
     *
     * @param room the coordinator's resource
     * @param spec the reload
     * @return the command's id, or empty if the queue refused it
     */
    Optional<CommandId> enqueue(ResourceId room, ReloadSpec spec);

    /**
     * Waits for a queued command to be final.
     *
     * @param id the command
     * @param patience the longest to wait
     * @throws InterruptedException if interrupted while waiting
     */
    void await(CommandId id, Duration patience) throws InterruptedException;

    /**
     * Tells whether a ramp covers any of the players.
     *
     * @param catalogue the rooms
     * @param players the players
     * @return true if one does
     */
    boolean rampCovers(Catalogue catalogue, Collection<PlayerId> players);
}
