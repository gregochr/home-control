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
 * @param metadataItemId the {@code id} of the item inside the metadata, or null: a favourite with no {@code res}
 *     is played from it
 * @param artUri the favourite's own {@code upnp:albumArtURI}, or null; a reference that is never shown
 */
public record Favourite(String id, String title, FavouriteType type, String uri, String metadata,
                        String metadataClass, String metadataItemId, String artUri) {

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
     * A favourite whose metadata holds no item id and which has no art.
     *
     * @param id the item id
     * @param title the title
     * @param type the type
     * @param uri the URI, or null
     * @param metadata the metadata, or null
     * @param metadataClass the class inside the metadata, or null
     */
    public Favourite(String id, String title, FavouriteType type, String uri, String metadata,
                     String metadataClass) {
        this(id, title, type, uri, metadata, metadataClass, null, null);
    }

    /**
     * A favourite which has no art.
     *
     * @param id the item id
     * @param title the title
     * @param type the type
     * @param uri the URI, or null
     * @param metadata the metadata, or null
     * @param metadataClass the class inside the metadata, or null
     * @param metadataItemId the id of the item inside the metadata, or null
     */
    public Favourite(String id, String title, FavouriteType type, String uri, String metadata,
                     String metadataClass, String metadataItemId) {
        this(id, title, type, uri, metadata, metadataClass, metadataItemId, null);
    }

    /**
     * Why this favourite can never be played, if it cannot: a shortcut has nothing to play, metadata that cannot be
     * read costs the class, and a favourite whose scheme has no route has nowhere to go.
     *
     * @return the reason, or empty if it can be played
     */
    public Optional<String> unplayableReason() {
        if (type == FavouriteType.SHORTCUT) {
            return Optional.of(NO_PLAYABLE_URI);
        }
        if (metadata != null && metadataClass == null) {
            return Optional.of(UNREADABLE_METADATA);
        }
        return FavouriteRouting.of(this) instanceof FavouriteRouting.Route.None ? Optional.of(NO_PLAYABLE_URI)
            : Optional.empty();
    }

    /**
     * Tells whether the service knows how to play the favourite.
     *
     * @return false for a shortcut, one whose metadata cannot be read, and one whose scheme has no route
     */
    public boolean playable() {
        return unplayableReason().isEmpty();
    }

    @Override
    public String toString() {
        return "Favourite[type=" + type + ", hasUri=" + (uri != null) + ", hasMetadata=" + (metadata != null) + "]";
    }
}
