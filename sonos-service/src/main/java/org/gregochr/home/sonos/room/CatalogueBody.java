package org.gregochr.home.sonos.room;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.SpeakerItem;
import org.gregochr.home.sonos.device.Topology;

/**
 * The body of {@code GET /v1/catalogue}: rooms, favourites, households and what could not be resolved. Nothing here
 * is a URI, an address or a device id.
 *
 * @param rooms the rooms
 * @param favourites the favourites
 * @param households the households found
 * @param unresolved what matched nothing or collided
 * @param items the music items the service can be asked to play
 */
public record CatalogueBody(List<RoomBody> rooms, List<FavouriteBody> favourites, List<HouseholdBody> households,
                            List<UnresolvedBody> unresolved, List<PlayableBody> items) {

    /**
     * A music service whose items can be played.
     *
     * @param provider its API name
     * @param types the API names of the types of item that can be played
     */
    public record PlayableBody(String provider, List<String> types) {
    }

    /**
     * A room.
     *
     * @param key the room's key
     * @param id its hashed id
     * @param name its name
     * @param model the speaker's model, or null until read
     * @param coordinator the key of its group's coordinator, or null if unknown
     * @param volumeCap its effective volume cap
     * @param pinned true if its key came from a pin
     */
    public record RoomBody(String key, String id, String name, String model, String coordinator, int volumeCap,
                           boolean pinned) {
    }

    /**
     * A favourite.
     *
     * @param key the favourite's key
     * @param id its hashed id
     * @param name its title
     * @param type radio, playlist, album, artist, track, container or other
     * @param playable whether the service can play it
     * @param pinned true if its key came from a pin
     * @param art the keyed id of its art, or null when it has none or none that can be fetched
     * @param item the music item its address names, as {@code POST /v1/rooms/{room}/item} takes it, or null
     */
    public record FavouriteBody(String key, String id, String name, String type, boolean playable,
                                boolean pinned, String art, ItemValue item) {
    }

    /**
     * A household.
     *
     * @param id its hashed id
     * @param players how many players it has, known for the household that is followed
     * @param chosen true for the household that is followed
     */
    public record HouseholdBody(String id, Integer players, boolean chosen) {
    }

    /**
     * Something unresolved.
     *
     * @param kind what kind
     * @param id the device's hashed id, if any
     * @param reason why
     * @param key the pinned or configured key, if any
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UnresolvedBody(String kind, String id, String reason, String key) {
    }

    /**
     * Describes a catalogue.
     *
     * @param catalogue the catalogue
     * @param topology the last topology, which says who coordinates each room, or null
     * @return the body
     */
    public static CatalogueBody of(Catalogue catalogue, Topology topology) {
        return new CatalogueBody(
            catalogue.rooms().stream().map(room -> new RoomBody(room.key().value(), room.id(), room.name(),
                room.model(), coordinator(room, catalogue, topology), room.volumeCap(), room.pinned())).toList(),
            catalogue.favourites().stream().map(favourite -> new FavouriteBody(favourite.key().value(),
                favourite.id(), favourite.name(), favourite.type(), favourite.playable(), favourite.pinned(),
                favourite.art(), SpeakerItem.read(favourite.uri()).map(ItemValue::of).orElse(null))).toList(),
            catalogue.households().stream().map(household -> new HouseholdBody(household.id(),
                household.players(), household.chosen())).toList(),
            catalogue.unresolved().stream().map(entry -> new UnresolvedBody(entry.kind(), entry.id(),
                entry.reason(), entry.key())).toList(),
            playable());
    }

    private static List<PlayableBody> playable() {
        return Stream.of(MusicItem.Provider.values()).filter(SpeakerItem::plays)
            .map(provider -> new PlayableBody(provider.label(), Stream.of(MusicItem.Type.values())
                .filter(provider::has).map(MusicItem.Type::label).toList()))
            .toList();
    }

    private static String coordinator(Catalogue.RoomEntry room, Catalogue catalogue, Topology topology) {
        return Optional.ofNullable(topology).flatMap(known -> known.groupOf(room.player())).map(Group::coordinator)
            .flatMap(catalogue::roomOf).map(entry -> entry.key().value()).orElse(null);
    }
}
