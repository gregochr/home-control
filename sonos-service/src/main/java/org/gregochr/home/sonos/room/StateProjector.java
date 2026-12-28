package org.gregochr.home.sonos.room;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.platform.core.state.Unknown;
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
     */
    record Lookups(ArtIds artIds, KeptVersions<String> relayHeld) {

        /** With nothing held yet. */
        static Lookups with(ArtIds artIds) {
            return new Lookups(artIds, new KeptVersions<>());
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
        String art = idOf(artRef(shared, lookups.artIds().rules()), lookups.artIds());
        return new RoomState(room.id(), status.usable(), status.apiDisabled(), grouping.coordinator(),
            grouping.members(), shared.transport() == null ? null : shared.transport().name(), own.volume(),
            own.muted(), own.fixedVolume(), TrackLeaks.clean(shared.track(), mark, shared.avTransportUri()),
            source(shared.source()),
            favourite(catalogue, mediaUri, playedNow ? mark : null),
            SpeakerItem.read(mediaUri).map(ItemValue::of).orElse(null),
            playedNow ? mark.streamTitle() : null, art,
            Unknown.of(RoomState.class, unknown(own, shared, status, topology, new Media(art, playedNow,
                playedNow && mark.favourite() != null, catalogue.favouritesWithUri(mediaUri).size()))),
            MediaUris.key(mediaUri));
    }

    /** What is loaded, as far as it bears on what is unknown. */
    private record Media(String art, boolean playedNow, boolean favouriteNamed, int candidates) {
    }

    /**
     * The members not said yet: by the speaker, or, where the answer depends on what was played on it, by this run.
     */
    private static List<String> unknown(PlayerParts own, PlayerParts shared, PlayerStatus status, Topology topology,
                                        Media media) {
        List<String> names = new ArrayList<>();
        if (!status.contacted()) {
            Collections.addAll(names, "online", "apiDisabled");
        }
        if (topology == null) {
            Collections.addAll(names, "coordinator", "members");
        }
        ownUnknown(own, names);
        sharedUnknown(shared, media, names);
        return names;
    }

    private static void ownUnknown(PlayerParts own, List<String> names) {
        if (own.volume() == null) {
            names.add("volume");
        }
        if (own.muted() == null) {
            names.add("muted");
        }
        if (own.fixedVolume() == null) {
            names.add("fixedVolume");
        }
    }

    private static void sharedUnknown(PlayerParts shared, Media media, List<String> names) {
        if (shared.transport() == null) {
            names.add("playback");
        }
        if (shared.source() == null) {
            names.add("source");
        }
        if (!shared.heard().track()) {
            names.add("track");
        }
        if (media.art() == null && (!shared.heard().track()
            || shared.trackArt() == null && !shared.heard().metadata())) {
            names.add("art");
        }
        if (!shared.mediaSaid()) {
            Collections.addAll(names, "favourite", "item", "streamTitle");
        } else if (!media.playedNow() && shared.sinceBeforeThisRun()) {
            inherited(shared, media, names);
        }
    }

    /** What was there before this run: whether this service started it, and as which favourite, is not known. */
    private static void inherited(PlayerParts shared, Media media, List<String> names) {
        if (shared.source() == SourceKind.STREAM || shared.source() == SourceKind.RADIO) {
            names.add("streamTitle");
        }
        if (!media.favouriteNamed() && media.candidates() > 1) {
            names.add("favourite");
        }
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
     * @param allContacted whether every player has been reached, or found not to be
     * @param relay the radio relay's state
     * @param favouritesKnown whether the favourites have been read, without which an unresolved pin cannot be told
     * @return the state
     */
    static HomeState home(Catalogue catalogue, HouseholdStatus household, boolean anyUsable, boolean apiDisabled,
                          boolean allContacted, String relay, boolean favouritesKnown) {
        List<String> unresolved = catalogue.unresolved().stream().map(Catalogue.Unresolved::label).distinct().sorted()
            .toList();
        List<String> unknown = unknownHome(household, favouritesKnown);
        if (household.searched() && !allContacted && !anyUsable) {
            unknown.add("online");
        }
        if (household.searched() && !allContacted && !apiDisabled) {
            unknown.add("apiDisabled");
        }
        return new HomeState(household.chosen(), anyUsable, household.playersFound(),
            household.discovery().name().toLowerCase(Locale.ROOT), apiDisabled, household.eventsSilent(),
            unresolved, relay, Unknown.of(HomeState.class, unknown));
    }

    /** What of the household is unknown, whatever its players say. */
    private static List<String> unknownHome(HouseholdStatus household, boolean favouritesKnown) {
        List<String> names = new ArrayList<>();
        if (!household.searched()) {
            Collections.addAll(names, "id", "online", "playersFound", "discovery", "apiDisabled", "unresolved");
        } else if (household.playersFound() > 0 && !favouritesKnown) {
            names.add("unresolved");
        }
        return names;
    }

    private static String source(SourceKind kind) {
        if (kind == null) {
            return null;
        }
        return kind == SourceKind.MEMBER ? SourceKind.OTHER.name().toLowerCase(Locale.ROOT)
            : kind.name().toLowerCase(Locale.ROOT);
    }
}
