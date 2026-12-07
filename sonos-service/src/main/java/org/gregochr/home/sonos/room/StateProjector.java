package org.gregochr.home.sonos.room;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Topology;

/** Works a room's, and the household's, reported state out of what the devices said. Pure. */
final class StateProjector {

    private StateProjector() {
    }

    /**
     * A room's state.
     *
     * @param room the room
     * @param catalogue the catalogue, which names the other rooms of the group
     * @param topology the last topology, or null
     * @param parts everything reported so far, by player
     * @param status whether the room's player is online
     * @return the state
     */
    static RoomState room(Catalogue.RoomEntry room, Catalogue catalogue, Topology topology,
                          Map<PlayerId, PlayerParts> parts, PlayerStatus status) {
        if (room.sleeping()) {
            return RoomState.asleep(room.id());
        }
        Optional<Group> group = topology == null ? Optional.empty() : topology.groupOf(room.player());
        PlayerId coordinator = group.map(Group::coordinator).orElse(room.player());
        List<PlayerId> memberIds = group.map(Group::members).orElse(List.of(room.player()));
        List<String> members = memberIds.stream().flatMap(member -> catalogue.roomOf(member).stream())
            .map(entry -> entry.key().value()).sorted().toList();
        PlayerParts own = parts.getOrDefault(room.player(), PlayerParts.EMPTY);
        PlayerParts shared = parts.getOrDefault(coordinator, PlayerParts.EMPTY);
        return new RoomState(room.id(), status.online(), status.apiDisabled(),
            catalogue.roomOf(coordinator).map(entry -> entry.key().value()).orElse(null), members,
            shared.transport() == null ? null : shared.transport().name(), own.volume(), own.muted(),
            own.fixedVolume(), shared.track(), source(shared.source()),
            catalogue.favouriteWithUri(shared.avTransportUri()).map(entry -> entry.key().value()).orElse(null),
            null);
    }

    /**
     * The household's state.
     *
     * @param catalogue the catalogue
     * @param household what discovery knows
     * @param online whether any player is online
     * @param apiDisabled whether any player refuses the service
     * @return the state
     */
    static HomeState home(Catalogue catalogue, HouseholdStatus household, boolean online, boolean apiDisabled) {
        List<String> unresolved = catalogue.unresolved().stream().map(Catalogue.Unresolved::label).distinct().sorted()
            .toList();
        return new HomeState(household.chosen(), online, household.playersFound(),
            household.discovery().name().toLowerCase(Locale.ROOT), apiDisabled, household.eventsSilent(),
            unresolved);
    }

    private static String source(SourceKind kind) {
        if (kind == null) {
            return null;
        }
        return kind == SourceKind.MEMBER ? SourceKind.OTHER.name().toLowerCase(Locale.ROOT)
            : kind.name().toLowerCase(Locale.ROOT);
    }
}
