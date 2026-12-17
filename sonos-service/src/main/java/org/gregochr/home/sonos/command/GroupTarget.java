package org.gregochr.home.sonos.command;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RoomStates;

/**
 * One member of a group that a group volume writes to. The members come from the topology, so a visible room that
 * has no catalogue key (a name collision, say) is still written; it has no command queue to sweep, and it is capped
 * at the global maximum because it has no cap of its own. A member the catalogue has not seen yet is not written.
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

    /**
     * The resources of the members that have a key, which is where a ramp's tracked rooms are keyed.
     *
     * @param targets the members
     * @return their resources
     */
    static Set<ResourceId> resources(List<GroupTarget> targets) {
        Set<ResourceId> found = new HashSet<>();
        targets.forEach(target -> target.resource().ifPresent(found::add));
        return found;
    }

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
     * Every member of a group that the catalogue knows about, in write order. A member with a key has its own cap.
     * A member the assembler has seen but gave no key (a name collision, say) is capped at {@code maxVolume}. A
     * member the assembler has not seen yet (the link's cache is ahead of the catalogue) is left out: its cap is not
     * known, so it is not written, rather than written at a cap that may be above its own.
     *
     * @param group the group, from the link's cache
     * @param published the catalogue and the topology it was built from, read together
     * @param maxVolume the cap of a member with no key
     * @return the targets
     */
    static List<GroupTarget> of(Group group, RoomStates.Published published, int maxVolume) {
        Catalogue catalogue = published.catalogue();
        Topology seen = published.topology();
        return group.members().stream()
            .filter(player -> known(catalogue, seen, player))
            .map(player -> catalogue.roomOf(player)
                .map(GroupTarget::keyed)
                .orElseGet(() -> new GroupTarget(player, null, player.hashed(), maxVolume)))
            .sorted(ORDER).toList();
    }

    /**
     * Whether the assembler knows the player: it has a room in the catalogue (a key and a cap, even if the player is
     * not visible in the topology the catalogue was built from), or the topology it has seen shows the player (so a
     * member with no key is written under the global cap). A player in neither is one the link's cache has and the
     * assembler has not seen yet.
     */
    private static boolean known(Catalogue catalogue, Topology seen, PlayerId player) {
        if (catalogue.roomOf(player).isPresent()) {
            return true;
        }
        return seen != null && seen.player(player).isPresent();
    }
}
