package org.gregochr.home.sonos.room;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.SpeakerItem;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TransportState;

/** Works a room's, and the household's, reported state out of what the devices said. Pure. */
final class StateProjector {

    private static final String MEMBER_PREFIX = "x-rincon:";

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
     * Everything a room's state is worked out from, beside its own player's status.
     *
     * @param catalogue the catalogue, which names the other rooms of the group
     * @param topology the last topology, or null
     * @param parts everything reported so far, by player
     * @param played what the service last played on each coordinator, to name a favourite or a stream
     * @param foundLoaded the media keys of what players were already loaded with when first read
     * @param favouritesKnown whether the favourites have been read
     */
    record View(Catalogue catalogue, Topology topology, Map<PlayerId, PlayerParts> parts,
                Map<PlayerId, Played> played, Set<String> foundLoaded, boolean favouritesKnown) {
    }

    /**
     * A room's state. A relay address is mapped back to its favourite's own URI first, so the favourite and the
     * media key are as they are for a station played directly.
     *
     * @param room the room
     * @param view what the speakers and this service said
     * @param status whether the room's player is online
     * @param lookups what else the state is worked out with
     * @return the state
     */
    static RoomState room(Catalogue.RoomEntry room, View view, PlayerStatus status, Lookups lookups) {
        if (room.sleeping()) {
            return RoomState.asleep(room.id());
        }
        PlayerId coordinator = coordinatorOf(room, view.topology());
        GroupingValue grouping = GroupingValue.of(view.catalogue(), view.topology(), room.player());
        PlayerParts own = view.parts().getOrDefault(room.player(), PlayerParts.EMPTY);
        // while the topology and the speaker's own transport disagree about who leads, neither is believed
        boolean settled = !disagrees(own, room.player(), coordinator);
        Loaded loaded = Loaded.of(view, coordinator, settled, lookups);
        return RoomState.of(new RoomState.Said(Known.of(room.id()), status.saidUsable(), status.refuses(),
            Known.of(grouping.coordinator()).onlyIf(view.topology() != null),
            Known.of(grouping.members()).onlyIf(view.topology() != null),
            loaded.playback(), said(own.volume()), said(own.muted()), said(own.fixedVolume()), loaded.track(),
            loaded.source(), loaded.favouriteKey(view), loaded.item(), loaded.streamTitle(view),
            loaded.art(lookups.artIds())), MediaUris.key(loaded.mediaUri()));
    }

    /** A value a speaker has reported: one it has not is unknown. */
    private static <T> Known<T> said(T value) {
        return Known.of(value).onlyIf(value != null);
    }

    /**
     * What a room's coordinator is loaded with.
     *
     * @param shared the coordinator's reported parts
     * @param settled whether the room's transport and the topology agree about who leads
     * @param mediaUri the address loaded, a relay's mapped back to the favourite's own
     * @param played what the service last played on the coordinator, or null
     * @param playedNow whether that is what is still loaded
     */
    private record Loaded(PlayerParts shared, boolean settled, String mediaUri, Played played, boolean playedNow) {

        static Loaded of(View view, PlayerId coordinator, boolean settled, Lookups lookups) {
            PlayerParts shared = view.parts().getOrDefault(coordinator, PlayerParts.EMPTY);
            Played mark = view.played().get(coordinator);
            String mediaUri = RelayUris.unmapped(shared.mediaUri(), view.catalogue(), lookups.relayHeld());
            return new Loaded(shared, settled, mediaUri, mark,
                mark != null && MediaUris.same(mark.uri(), mediaUri));
        }

        private boolean media() {
            return settled && shared.mediaSaid();
        }

        Known<String> playback() {
            TransportState transport = shared.transport();
            return Known.of(transport == null ? null : transport.name()).onlyIf(settled && transport != null);
        }

        Known<String> source() {
            return Known.of(StateProjector.source(shared.source())).onlyIf(settled && shared.source() != null);
        }

        Known<Track> track() {
            return Known.of(TrackLeaks.clean(shared.track(), played, shared.avTransportUri()))
                .onlyIf(settled && shared.trackSaid() && shared.avTransportUri() != null);
        }

        /**
         * With nothing loaded there is no favourite whatever the list holds; else only the list can tell, and two
         * at one address cannot be told apart unless this service played one of them.
         */
        Known<String> favouriteKey(View view) {
            String key = favourite(view.catalogue(), mediaUri, playedNow ? played : null);
            boolean named = playedNow && key != null && key.equals(played.favourite());
            boolean nothingLoaded = mediaUri == null || mediaUri.isEmpty();
            boolean listTells = view.favouritesKnown()
                && view.catalogue().favouritesWithUri(mediaUri).size() < 2;
            return Known.of(key).onlyIf(media() && (named || nothingLoaded || listTells));
        }

        Known<ItemValue> item() {
            return Known.of(SpeakerItem.read(mediaUri).map(ItemValue::of).orElse(null)).onlyIf(media());
        }

        Known<String> streamTitle(View view) {
            return Known.of(playedNow ? played.streamTitle() : null)
                .onlyIf(media() && (playedNow || !inherited(view, shared)));
        }

        Known<String> art(ArtIds artIds) {
            String art = idOf(artRef(shared, artIds.rules()), artIds);
            boolean told = art != null || shared.trackSaid() && (shared.trackArt() != null || shared.metadataSaid());
            return Known.of(art).onlyIf(settled && told);
        }
    }

    /**
     * Whether a player's own transport and the topology disagree about who leads it, as they do for a moment while
     * rooms are joined and unjoined.
     */
    private static boolean disagrees(PlayerParts own, PlayerId player, PlayerId coordinator) {
        if (own.source() == null || own.avTransportUri() == null) {
            return false;
        }
        boolean follows = own.source() == SourceKind.MEMBER;
        if (player.equals(coordinator)) {
            return follows;
        }
        return !follows || !own.avTransportUri().equals(MEMBER_PREFIX + coordinator.uuid());
    }

    /** A stream that was there before this run may or may not be one this service started, so has a title or none. */
    private static boolean inherited(View view, PlayerParts shared) {
        String key = MediaUris.key(shared.mediaUri());
        return (shared.source() == SourceKind.STREAM || shared.source() == SourceKind.RADIO)
            && key != null && view.foundLoaded().contains(key);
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
     * @param players the status of every visible player, or null before the first topology
     * @param relay the radio relay's state, or null before its first status
     * @param favouritesKnown whether the favourites have been read, without which an unresolved pin cannot be told
     * @return the state
     */
    static HomeState home(Catalogue catalogue, HouseholdStatus household, List<PlayerStatus> players, String relay,
                          boolean favouritesKnown) {
        boolean found = players != null;
        List<String> unresolved = catalogue.unresolved().stream().map(Catalogue.Unresolved::label).distinct().sorted()
            .toList();
        return HomeState.of(new HomeState.Said(
            Known.of(household.chosen()).onlyIf(found && household.chosen() != null),
            // the household's commands work while any player is usable, and are refused only when every one is not
            found ? any(players.stream().map(PlayerStatus::saidUsable).toList()) : Known.unknown(),
            Known.of(household.playersFound()).onlyIf(found),
            Known.of(household.discovery().name().toLowerCase(Locale.ROOT)).onlyIf(found || household.searched()),
            found ? anyRefuses(players) : Known.unknown(),
            household.silence(),
            Known.of(unresolved).onlyIf(found && favouritesKnown),
            Known.of(relay).onlyIf(relay != null)));
    }

    /** True if any is; false once every one is known not to be. */
    private static Known<Boolean> any(List<Known<Boolean>> each) {
        boolean one = each.stream().anyMatch(known -> Boolean.TRUE.equals(known.value()));
        return Known.of(one).onlyIf(one || each.stream().allMatch(Known::said));
    }

    /**
     * Whether any player refuses the service. A player known to be offline cannot be asked and holds nothing up, but
     * one not yet tried does, and with no API answer at all nothing is known.
     */
    private static Known<Boolean> anyRefuses(List<PlayerStatus> players) {
        boolean one = players.stream().anyMatch(PlayerStatus::apiDisabled);
        boolean settled = players.isEmpty()
            || players.stream().anyMatch(status -> status.refuses().said())
            && players.stream().allMatch(status -> status.refuses().said()
                || status.reachable().said() && !status.online());
        return Known.of(one).onlyIf(one || settled);
    }

    private static String source(SourceKind kind) {
        if (kind == null) {
            return null;
        }
        return kind == SourceKind.MEMBER ? SourceKind.OTHER.name().toLowerCase(Locale.ROOT)
            : kind.name().toLowerCase(Locale.ROOT);
    }
}
