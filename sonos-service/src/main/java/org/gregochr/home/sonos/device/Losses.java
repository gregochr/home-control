package org.gregochr.home.sonos.device;

import java.util.Set;

/**
 * Everything found lost since the listeners were last told, told in one go (ADR-0045).
 *
 * @param players the players' services that may have changed unheard
 * @param topology whether a change of grouping may have been missed
 * @param favourites whether a change to the favourites may have been missed
 */
public record Losses(Set<Source> players, boolean topology, boolean favourites) {

    /**
     * One service of one player.
     *
     * @param player the player
     * @param service the service
     */
    public record Source(PlayerId player, EventService service) {
    }
}
