package org.gregochr.home.sonos.device;

import java.net.InetAddress;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The household as one read of its zone group state. Immutable.
 *
 * @param players the visible players, which are the rooms
 * @param groups the groups, each with the rooms it holds
 * @param nonRooms invisible, satellite and bridge players
 * @param vanished the players the household lists as vanished, with their reasons
 * @param readSeq which read of the household this is: the link numbers each read when its request starts, and a
 *     cache publishes only a read newer than the one it holds (0 for a topology no read numbered)
 */
public record Topology(List<Player> players, List<Group> groups, List<NonRoom> nonRooms,
                       List<VanishedDevice> vanished, long readSeq) {

    /**
     * Creates a topology no read has numbered.
     *
     * @param players the visible players
     * @param groups the groups
     * @param nonRooms invisible, satellite and bridge players
     * @param vanished the vanished players
     */
    public Topology(List<Player> players, List<Group> groups, List<NonRoom> nonRooms,
                    List<VanishedDevice> vanished) {
        this(players, groups, nonRooms, vanished, 0L);
    }

    /**
     * The same household, as read number {@code seq}.
     *
     * @param seq the read's number
     * @return a copy that carries it
     */
    public Topology withReadSeq(long seq) {
        return new Topology(players, groups, nonRooms, vanished, seq);
    }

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

    /**
     * Finds the coordinator of the group a room is in.
     *
     * @param id the room's player
     * @return the coordinator, or empty if the room is in no group or its group has no known coordinator
     */
    public Optional<PlayerId> coordinatorOf(PlayerId id) {
        return groupOf(id).map(Group::coordinator);
    }

    /**
     * The addresses of the household's speakers: the rooms' players and those bonded to them.
     *
     * @return the addresses
     */
    public Set<InetAddress> speakers() {
        return Stream.concat(players.stream().map(Player::address), nonRooms.stream().map(NonRoom::address)
            .filter(Objects::nonNull)).map(found -> found.getAddress()).collect(Collectors.toSet());
    }

    /**
     * The addresses of the speakers of one group: its members and those bonded to them.
     *
     * @param coordinator the group's coordinator
     * @return the addresses
     */
    public Set<InetAddress> speakersWith(PlayerId coordinator) {
        List<PlayerId> members = groupOf(coordinator).map(Group::members).orElse(List.of(coordinator));
        return Stream.concat(
                players.stream().filter(player -> members.contains(player.id())).map(Player::address),
                nonRooms.stream().filter(other -> coordinator.equals(other.coordinator())).map(NonRoom::address)
                    .filter(Objects::nonNull))
            .map(found -> found.getAddress()).collect(Collectors.toSet());
    }
}
