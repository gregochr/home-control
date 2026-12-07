package org.gregochr.home.sonos.device;

import java.util.List;
import java.util.Optional;

/**
 * The household as one read of its zone group state. Immutable.
 *
 * @param players the visible players, which are the rooms
 * @param groups the groups, each with the rooms it holds
 * @param nonRooms invisible, satellite and bridge players
 * @param vanished the players the household lists as vanished, with their reasons
 */
public record Topology(List<Player> players, List<Group> groups, List<NonRoom> nonRooms,
                       List<VanishedDevice> vanished) {

    /**
     * Copies the lists.
     *
     * @throws NullPointerException if a list is null
     */
    public Topology {
        players = List.copyOf(players);
        groups = List.copyOf(groups);
        nonRooms = List.copyOf(nonRooms);
        vanished = List.copyOf(vanished);
    }

    /**
     * Finds a room by its player id.
     *
     * @param id the player
     * @return the room, or empty if the player is not a visible one
     */
    public Optional<Player> player(PlayerId id) {
        return players.stream().filter(player -> player.id().equals(id)).findFirst();
    }

    /**
     * Finds the group a room is in.
     *
     * @param id the room's player
     * @return its group, or empty if it is in none
     */
    public Optional<Group> groupOf(PlayerId id) {
        return groups.stream().filter(group -> group.members().contains(id)).findFirst();
    }
}
