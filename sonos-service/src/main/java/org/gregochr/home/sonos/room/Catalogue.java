package org.gregochr.home.sonos.room;

import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.PlayerId;

/**
 * What the household has, as keys a client can use: its rooms, its favourites, the households found and whatever
 * could not be given a key. It holds the parts that change rarely; which room is in which group is state, not
 * catalogue.
 *
 * @param rooms every room that can be addressed, including a sleeping portable (sorted by key)
 * @param favourites the favourites with a key (sorted by key)
 * @param households every household found
 * @param unresolved what could not be resolved, sorted
 */
public record Catalogue(List<RoomEntry> rooms, List<FavouriteEntry> favourites, List<HouseholdEntry> households,
                        List<Unresolved> unresolved) {

    /** Nothing found yet. */
    public static final Catalogue EMPTY = new Catalogue(List.of(), List.of(), List.of(), List.of());

    /**
     * One room.
     *
     * @param key the room's key
     * @param id the room's hashed id
     * @param player the room's visible player
     * @param name the room's name, cleaned
     * @param model the speaker's model, or null until it has been read
     * @param volumeCap the room's effective volume cap
     * @param sleeping true for a portable that has gone to sleep: still a room, but offline
     * @param pinned true if the room's key came from a pin
     */
    public record RoomEntry(ResourceKey key, String id, PlayerId player, String name, String model, int volumeCap,
                            boolean sleeping, boolean pinned) {

        /**
         * The room's resource.
         *
         * @return the resource
         */
        public ResourceId resource() {
            return SonosKinds.room(key);
        }
    }

    /**
     * One favourite.
     *
     * @param key the favourite's key
     * @param id the favourite's hashed id
     * @param name the favourite's title, cleaned
     * @param type radio, playlist, album, artist, track, container or other
     * @param playable true if the service knows how to play it
     * @param uri the address the favourite plays from once loaded (its route's address, which for a favourite with no
     *     {@code res} is the container address it is queued under, else the raw {@code res}), kept only to recognise
     *     it in a room's state; never shown
     * @param pinned true if the favourite's key came from a pin
     * @param artRef where the favourite's art is, or null when it has none or breaks the shape rules; never shown
     * @param art the keyed id of that reference, or null with it
     */
    public record FavouriteEntry(ResourceKey key, String id, String name, String type, boolean playable,
                                 String uri, boolean pinned, ArtRef artRef, String art) {

        /**
         * A favourite with no art.
         *
         * @param key the favourite's key
         * @param id the favourite's hashed id
         * @param name the favourite's title, cleaned
         * @param type radio, playlist, album, artist, track, container or other
         * @param playable true if the service knows how to play it
         * @param uri the favourite's own URI, or null
         * @param pinned true if the favourite's key came from a pin
         */
        public FavouriteEntry(ResourceKey key, String id, String name, String type, boolean playable, String uri,
                              boolean pinned) {
            this(key, id, name, type, playable, uri, pinned, null, null);
        }

        @Override
        public String toString() {
            return "FavouriteEntry[key=" + key + ", type=" + type + ", playable=" + playable + "]";
        }
    }

    /**
     * One household found.
     *
     * @param id the household's hashed id
     * @param players how many players it has, known only for the household that is followed
     * @param chosen true for the household that is followed
     */
    public record HouseholdEntry(String id, Integer players, boolean chosen) {
    }

    /**
     * Something that could not be given a key, or matched.
     *
     * @param kind what kind of thing: {@code rooms}, {@code favourites}, {@code household},
     *     {@code default-coordinator} or {@code max-volume-per-room}
     * @param id the device's hashed id, or null
     * @param reason why: {@code collision}, {@code no-key}, {@code pin-unmatched}, {@code no-room} or
     *     {@code unresolved}
     * @param key the pinned or configured key, or null
     */
    public record Unresolved(String kind, String id, String reason, String key) {

        /**
         * How the entry is listed in {@code household/home}.
         *
         * @return the kind, then the key or the id when there is one
         */
        public String label() {
            String detail = key != null ? key : id;
            return detail == null ? kind : kind + "/" + detail;
        }
    }

    /**
     * Finds a room by key.
     *
     * @param key the key
     * @return the room, or empty
     */
    public Optional<RoomEntry> room(ResourceKey key) {
        return rooms.stream().filter(room -> room.key().equals(key)).findFirst();
    }

    /**
     * Finds a room by its player.
     *
     * @param player the player
     * @return the room, or empty if the player has no key
     */
    public Optional<RoomEntry> roomOf(PlayerId player) {
        return rooms.stream().filter(room -> room.player().equals(player)).findFirst();
    }

    /**
     * The favourites, with a key, that a media URI names: the same station or item up to the parameters a speaker
     * rewrites (see {@link MediaUris}). More than one is possible when two favourites point at one thing.
     *
     * @param mediaUri what a room plays from, or null
     * @return the matching favourites, in key order; empty when none or the URI is null
     */
    List<FavouriteEntry> favouritesWithUri(String mediaUri) {
        return favourites.stream().filter(favourite -> MediaUris.same(favourite.uri(), mediaUri)).toList();
    }
}
