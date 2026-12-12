package org.gregochr.home.sonos.device;

import java.net.InetSocketAddress;
import java.util.Optional;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * The one way the art layer reaches a speaker (STEP-8, "Layering"). It is a port: the implementation, in
 * {@code upnp.link}, owns every fetch rule (the endpoint policy, the home subnet, the tailnet range, the host's own
 * addresses, the redirect and content checks), so the {@code art} layer holds no address rule and cannot bypass
 * them. A fetch takes no household lock and no queue, and it does not mark a player offline.
 */
public interface ArtSource {

    /**
     * Fetches an image from one speaker.
     *
     * @param source the player to ask
     * @param path the path and query, which have passed the shape rules
     * @param deadline when the fetch must be over
     * @return what came of it; never throws for a device failure
     */
    ArtResult fetch(PlayerId source, ArtPath path, Deadline deadline);

    /**
     * Says where a player is now.
     *
     * @param player the player
     * @return its current address, or empty if the household no longer has it
     */
    Optional<InetSocketAddress> address(PlayerId player);
}
