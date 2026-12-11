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
     * @param played what the service last played on each coordinator, to name a favourite or a stream
     * @param status whether the room's player is online
     * @return the state
     */
    static RoomState room(Catalogue.RoomEntry room, Catalogue catalogue, Topology topology,
                          Map<PlayerId, PlayerParts> parts, Map<PlayerId, Played> played, PlayerStatus status) {
        if (room.sleeping()) {
            return RoomState.asleep(room.id());
        }
        PlayerId coordinator = Optional.ofNullable(topology).flatMap(known -> known.groupOf(room.player()))
            .map(Group::coordinator).orElse(room.player());
        GroupingValue grouping = GroupingValue.of(catalogue, topology, room.player());
        PlayerParts own = parts.getOrDefault(room.player(), PlayerParts.EMPTY);
        PlayerParts shared = parts.getOrDefault(coordinator, PlayerParts.EMPTY);
        Played mark = played.get(coordinator);
        String mediaUri = shared.mediaUri();
        boolean playedNow = mark != null && MediaUris.same(mark.uri(), mediaUri);
        return new RoomState(room.id(), status.usable(), status.apiDisabled(), grouping.coordinator(),
            grouping.members(), shared.transport() == null ? null : shared.transport().name(), own.volume(),
            own.muted(), own.fixedVolume(), TrackLeaks.clean(shared.track(), mark, shared.avTransportUri()),
            source(shared.source()),
            favourite(catalogue, mediaUri, playedNow ? mark : null),
            playedNow ? mark.streamTitle() : null);
    }

    /**
     * The key of the favourite a room plays from. Candidates are the catalogue's favourites that name the media URI;
     * the service's own mark picks among them (it knows which alias it played when two favourites share one
     * station), and so never reports a key the catalogue no longer has. Without a mark, only a single candidate
     * is reported: two favourites for one station are ambiguous, so none is named.
     */
    private static String favourite(Catalogue catalogue, String mediaUri, Played current) {
        List<Catalogue.FavouriteEntry> candidates = catalogue.favouritesWithUri(mediaUri);
        if (current != null && current.favourite() != null
            && candidates.stream().anyMatch(entry -> entry.key().value().equals(current.favourite()))) {
            return current.favourite();
        }
        return candidates.size() == 1 ? candidates.getFirst().key().value() : null;
    }

    /**
     * The household's state.
     *
     * @param catalogue the catalogue
     * @param household what discovery knows
     * @param anyUsable whether any player is usable (online and not refusing the service): the reported
     *     {@code online}, as the commands' household check refuses only when every player refuses
     * @param apiDisabled whether any player refuses the service, kept as a diagnostic
     * @return the state
     */
    static HomeState home(Catalogue catalogue, HouseholdStatus household, boolean anyUsable, boolean apiDisabled) {
        List<String> unresolved = catalogue.unresolved().stream().map(Catalogue.Unresolved::label).distinct().sorted()
            .toList();
        return new HomeState(household.chosen(), anyUsable, household.playersFound(),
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
