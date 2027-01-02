package org.gregochr.home.sonos.device;

/** Whether what a player says it is loaded with agrees with who the topology says leads it. */
public final class Following {

    private static final String MEMBER_PREFIX = "x-rincon:";

    private Following() {
    }

    /**
     * Whether a player's own transport and the topology disagree about who leads it, as they do for a moment while
     * rooms are joined and unjoined. A player that has not said what it is loaded with contradicts nothing.
     *
     * @param source the kind of what it is loaded with, or null
     * @param uri what it is loaded with, or null
     * @param player the player
     * @param coordinator who the topology says leads it, itself included
     * @return true if they disagree
     */
    public static boolean contradicts(SourceKind source, String uri, PlayerId player, PlayerId coordinator) {
        if (source == null || uri == null) {
            return false;
        }
        boolean follows = source == SourceKind.MEMBER;
        if (player.equals(coordinator)) {
            return follows;
        }
        return !follows || !uri.equals(MEMBER_PREFIX + coordinator.uuid());
    }
}
