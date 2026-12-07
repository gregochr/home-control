package org.gregochr.home.sonos.device;

import java.util.Objects;
import java.util.Optional;

/**
 * A Sonos favourite, from a browse of {@code FV:2}. The URI and the metadata can carry music-service tokens, so
 * {@link #toString()} shows neither.
 *
 * @param id the item id, which the favourite's hashed id is made from
 * @param title the title, cleaned and cut to 200 characters
 * @param type the {@code r:type}
 * @param uri the {@code res} URI, or null (three of five favourites in the spike had none)
 * @param metadata the {@code r:resMD} document as a string, unescaped once, or null
 * @param metadataClass the {@code upnp:class} read from inside the metadata, or null
 */
public record Favourite(String id, String title, FavouriteType type, String uri, String metadata,
                        String metadataClass) {

    /** Why a favourite has no way to be played. The routing in step 4d may find further reasons. */
    public static final String NO_PLAYABLE_URI = "no-playable-uri";

    /** The reason for a favourite whose {@code r:resMD} could not be read, so its class is unknown. */
    public static final String UNREADABLE_METADATA = "unreadable-metadata";

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if the id, the title or the type is null
     */
    public Favourite {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(type, "type");
    }

    /**
     * Why this favourite can never be played, if it cannot: a shortcut has nothing to play.
     *
     * @return {@link #NO_PLAYABLE_URI}, or empty if routing may still find a way
     */
    public Optional<String> unplayableReason() {
        if (type == FavouriteType.SHORTCUT) {
            return Optional.of(NO_PLAYABLE_URI);
        }
        return metadata != null && metadataClass == null ? Optional.of(UNREADABLE_METADATA) : Optional.empty();
    }

    /**
     * Tells whether the favourite is playable as far as its type goes.
     *
     * @return false for a shortcut
     */
    public boolean playable() {
        return unplayableReason().isEmpty();
    }

    @Override
    public String toString() {
        return "Favourite[type=" + type + ", hasUri=" + (uri != null) + ", hasMetadata=" + (metadata != null) + "]";
    }
}
