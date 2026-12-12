package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One Sonos favourite on the Favourites and scenes page.
 *
 * @param favName the favourite's display name, or its key when it has none
 * @param favLetter the tile's letter, which stands where the art goes until it loads or when there is none
 * @param favKey the favourite's key
 * @param favType the type in words, such as {@code Radio station}
 * @param favPlayText {@code Playable}, {@code Can't be played} or {@code Unknown}
 * @param favPlayTone the CSS class suffix of the playable text's colour
 * @param favRequest the request, such as {@code POST /v1/rooms/{room}/favourites/radio_one}
 * @param favHasArt whether the favourite has art
 * @param favArt the art's address on the relay, without its leading slash; empty when there is none
 */
public record FavouriteRow(String favName, String favLetter, String favKey, String favType, String favPlayText,
        String favPlayTone, String favRequest, boolean favHasArt, String favArt) {

    /**
     * Checks the text parts.
     *
     * @throws NullPointerException if a text is null
     */
    public FavouriteRow {
        Objects.requireNonNull(favName, "favName");
        Objects.requireNonNull(favLetter, "favLetter");
        Objects.requireNonNull(favKey, "favKey");
        Objects.requireNonNull(favType, "favType");
        Objects.requireNonNull(favPlayText, "favPlayText");
        Objects.requireNonNull(favPlayTone, "favPlayTone");
        Objects.requireNonNull(favRequest, "favRequest");
        Objects.requireNonNull(favArt, "favArt");
    }
}
