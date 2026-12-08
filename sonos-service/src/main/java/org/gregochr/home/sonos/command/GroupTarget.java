package org.gregochr.home.sonos.command;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.Catalogue;

/**
 * One member of a group that a group volume writes to. The members come from the topology, so a visible room that
 * has no catalogue key (a name collision, say) is still written; it has no command queue to sweep, and it is capped
 * at the global maximum because it has no cap of its own.
 *
 * @param player the member's player
 * @param room the member's room, or null when it has no key
 * @param label what the member is called in logs and in a failure: its key, or its hashed id when it has no key
 * @param cap the highest volume the member may be given
 */
record GroupTarget(PlayerId player, Catalogue.RoomEntry room, String label, int cap) {

    /** Keyed members first, by key, then the rest, by hashed id. */
    private static final Comparator<GroupTarget> ORDER = Comparator.comparing((GroupTarget target) ->
        target.room() == null).thenComparing(GroupTarget::label);

    /** The resource whose queue holds this member's commands, or empty if the member has no key. */
    Optional<ResourceId> resource() {
        return Optional.ofNullable(room).map(Catalogue.RoomEntry::resource);
    }

    /**
     * A member that has a key: its own cap, and its key as its label.
     *
     * @param room the member's room
     * @return the target
     */
    static GroupTarget keyed(Catalogue.RoomEntry room) {
        return new GroupTarget(room.player(), room, room.key().value(), room.volumeCap());
    }

    /**
     * Every member of a group, in write order.
     *
     * @param group the group
     * @param catalogue the catalogue, for keys and caps
     * @param maxVolume the cap of a member with no key
     * @return the targets
     */
    static List<GroupTarget> of(Group group, Catalogue catalogue, int maxVolume) {
        return group.members().stream().map(player -> catalogue.roomOf(player)
                .map(GroupTarget::keyed)
                .orElseGet(() -> new GroupTarget(player, null, player.hashed(), maxVolume)))
            .sorted(ORDER).toList();
    }
}
