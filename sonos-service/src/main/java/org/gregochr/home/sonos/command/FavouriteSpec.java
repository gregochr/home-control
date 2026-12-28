package org.gregochr.home.sonos.command;

import java.util.List;

/**
 * Plays a named favourite. The favourite is found by its hashed id when it plays, so a rename in the Sonos app does
 * not break a pinned alias.
 *
 * @param alias the favourite's key, for state and problems
 * @param favouriteId the favourite's hashed id
 * @param members the rooms to group with, or null to keep the current grouping
 * @param volume the volume to set first, or null
 */
public record FavouriteSpec(String alias, String favouriteId, List<String> members, Integer volume)
    implements PlaySpec {

    /**
     * Copies the members.
     */
    public FavouriteSpec {
        members = members == null ? null : List.copyOf(members);
    }

    @Override
    public String relayId() {
        return favouriteId;
    }

    @Override
    public String name() {
        return "favourite";
    }
}
