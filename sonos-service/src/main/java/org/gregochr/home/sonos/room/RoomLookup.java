package org.gregochr.home.sonos.room;

import java.util.Optional;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.PlayerId;

/** The one-room lookup behind every room endpoint: a key to the catalogue's entry, or 404. */
public final class RoomLookup {

    private final RoomStates states;

    /**
     * Creates the lookup.
     *
     * @param states the assembler that holds the catalogue
     */
    public RoomLookup(RoomStates states) {
        this.states = states;
    }

    /**
     * Finds a room.
     *
     * @param key the key from the path
     * @return the room's catalogue entry
     * @throws org.gregochr.home.platform.core.problem.CommandRejectedException 404 {@code unknown-resource} if the
     *     key is malformed, matches no room, or names a room that has left the household
     */
    public Catalogue.RoomEntry find(String key) {
        if (!ResourceKey.isValid(key)) {
            throw SonosProblems.unknownRoom();
        }
        return states.catalogue().room(ResourceKey.of(key)).orElseThrow(SonosProblems::unknownRoom);
    }

    /**
     * Finds a room without raising, for a key inside a body.
     *
     * @param key a key that may be malformed or unknown
     * @return the room's entry, or empty
     */
    public Optional<Catalogue.RoomEntry> findOptional(String key) {
        if (!ResourceKey.isValid(key)) {
            return Optional.empty();
        }
        return states.catalogue().room(ResourceKey.of(key));
    }

    /**
     * The player a room key stands for, or last stood for before its room vanished.
     *
     * @param key a room key, which may be malformed or unknown
     * @return the player, or empty for a key never known
     */
    public Optional<PlayerId> lastPlayer(String key) {
        return states.lastPlayer(key);
    }

    /**
     * Whether a player's group is shown playing: its coordinator last reported playing, or on the way to it.
     *
     * @param player any player of the group
     * @return true if it is
     */
    public boolean showsPlaying(PlayerId player) {
        return states.showsPlaying(player);
    }

    /**
     * Finds a favourite in the cached list.
     *
     * @param alias the favourite's key from the path
     * @return the favourite's catalogue entry, or empty
     */
    public Optional<Catalogue.FavouriteEntry> favourite(String alias) {
        if (!ResourceKey.isValid(alias)) {
            return Optional.empty();
        }
        return states.catalogue().favourites().stream()
            .filter(favourite -> favourite.key().value().equals(alias)).findFirst();
    }
}
