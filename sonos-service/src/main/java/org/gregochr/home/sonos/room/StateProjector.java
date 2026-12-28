package org.gregochr.home.sonos.room;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.SpeakerItem;
import org.gregochr.home.sonos.device.Topology;

/** Works a room's, and the household's, reported state out of what the devices said. Pure. */
final class StateProjector {

    private StateProjector() {
    }

    /**
     * What a room's state is worked out with beside what the speakers say.
     *
     * @param artIds makes the id of the room's art
     * @param relayHeld the own URIs of the favourite versions the relay has taken rooms with
     * @param loads the stations each player was loaded with by number
     */
    record Lookups(ArtIds artIds, KeptVersions<String> relayHeld, LoadRecords loads) {

        /** With nothing held yet. */
        static Lookups with(ArtIds artIds) {
            return new Lookups(artIds, new KeptVersions<>(), new LoadRecords());
        }
    }

    /**
     * A room's state. A relay address is mapped back to its favourite's own URI first, so the favourite and the
     * media key are as they are for a station played directly.
     *
     * @param room the room
     * @param catalogue the catalogue, which names the other rooms of the group
     * @param topology the last topology, or null
     * @param parts everything reported so far, by player
     * @param played what the service last played on each coordinator, to name a favourite or a stream
     * @param status whether the room's player is online
     * @param lookups what else the state is worked out with
     * @return the state
     */
    static RoomState room(Catalogue.RoomEntry room, Catalogue catalogue, Topology topology,
                          Map<PlayerId, PlayerParts> parts, Map<PlayerId, Played> played, PlayerStatus status,
                          Lookups lookups) {
        if (room.sleeping()) {
            return RoomState.asleep(room.id());
        }
        PlayerId coordinator = coordinatorOf(room, topology);
        GroupingValue grouping = GroupingValue.of(catalogue, topology, room.player());
        PlayerParts own = parts.getOrDefault(room.player(), PlayerParts.EMPTY);
        PlayerParts shared = parts.getOrDefault(coordinator, PlayerParts.EMPTY);
        Played mark = played.get(coordinator);
        String mediaUri = RelayUris.unmapped(shared.mediaUri(), catalogue, lookups.relayHeld());
        boolean playedNow = mark != null && MediaUris.same(mark.uri(), mediaUri);
        return new RoomState(room.id(), status.usable(), status.apiDisabled(), grouping.coordinator(),
            grouping.members(), shared.transport() == null ? null : shared.transport().name(), own.volume(),
            own.muted(), own.fixedVolume(), TrackLeaks.clean(shared.track(), mark, shared.avTransportUri()),
            source(shared.source()),
            byNumber(shared.mediaUri(), coordinator, lookups.loads()) ? null
                : favourite(catalogue, mediaUri, playedNow ? mark : null),
            SpeakerItem.read(mediaUri).map(ItemValue::of).orElse(null),
            playedNow ? mark.streamTitle() : null, idOf(artRef(shared, lookups.artIds().rules()), lookups.artIds()),
            MediaUris.key(mediaUri));
    }

    /**
     * Whether the room plays a station by its number: its relay name says so, or the record of this service's load
     * does. Such a play names no favourite, though the address is one a favourite of the station has too.
     */
    private static boolean byNumber(String reported, PlayerId coordinator, LoadRecords loads) {
        return RelayUris.isStationName(reported) || loads.byNumber(coordinator, reported);
    }

    /**
     * The player that coordinates a room's group: its own player when no topology is known or it is in no group.
     *
     * @param room the room
     * @param topology the last topology, or null
     * @return the coordinator
     */
    static PlayerId coordinatorOf(Catalogue.RoomEntry room, Topology topology) {
        return Optional.ofNullable(topology).flatMap(known -> known.groupOf(room.player()))
            .map(Group::coordinator).orElse(room.player());
    }

    /**
     * The art of what a coordinator plays: its current track's, else the art of what it is loaded with (a radio
     * station's logo). A reference that breaks the shape rules, or is outside art that the setting does not allow, is
     * none, so no client is told to ask for art that can never be fetched. Fetch-time checks (the topology, the
     * subnet, the address rules) are not applied here.
     *
     * @param shared the coordinator's reported parts
     * @param rules which references are art
     * @return the reference, or null
     */
    static ArtRef artRef(PlayerParts shared, ArtRules rules) {
        ArtRef reference = shared.trackArt() != null ? shared.trackArt() : shared.avTransportArt();
        return reference != null && rules.parse(reference.uri()).isPresent() ? reference : null;
    }

    /**
     * The keyed id of a reference.
     *
     * @param reference the reference, or null
     * @param artIds makes the ids
     * @return the id, or null for no reference
     */
    static String idOf(ArtRef reference, ArtIds artIds) {
        return reference == null ? null : artIds.of(reference);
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
     * @param relay the radio relay's state
     * @return the state
     */
    static HomeState home(Catalogue catalogue, HouseholdStatus household, boolean anyUsable, boolean apiDisabled,
                          String relay) {
        List<String> unresolved = catalogue.unresolved().stream().map(Catalogue.Unresolved::label).distinct().sorted()
            .toList();
        return new HomeState(household.chosen(), anyUsable, household.playersFound(),
            household.discovery().name().toLowerCase(Locale.ROOT), apiDisabled, household.eventsSilent(),
            unresolved, relay);
    }

    private static String source(SourceKind kind) {
        if (kind == null) {
            return null;
        }
        return kind == SourceKind.MEMBER ? SourceKind.OTHER.name().toLowerCase(Locale.ROOT)
            : kind.name().toLowerCase(Locale.ROOT);
    }
}
