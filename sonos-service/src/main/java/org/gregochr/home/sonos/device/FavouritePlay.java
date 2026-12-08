package org.gregochr.home.sonos.device;

import java.util.Objects;

/**
 * What a favourite's play came to when no call failed. The URI the coordinator was loaded with can carry a
 * music-service token, so {@link #toString()} does not show it.
 *
 * @param kind what happened
 * @param uri the AVTransport URI the coordinator now has (the favourite's own, or the queue's), or null unless
 *     {@link Kind#PLAYED}
 */
public record FavouritePlay(Kind kind, String uri) {

    /** What a favourite's play came to. */
    public enum Kind {

        /** The favourite is playing. */
        PLAYED,

        /** The browse no longer lists the favourite. */
        GONE,

        /** The favourite has nothing the service knows how to play; nothing was sent. */
        NO_PLAYABLE_URI
    }

    /**
     * Checks the kind.
     *
     * @throws NullPointerException if the kind is null
     */
    public FavouritePlay {
        Objects.requireNonNull(kind, "kind");
    }

    /**
     * The favourite is playing.
     *
     * @param uri the URI the coordinator now has
     * @return the result
     */
    public static FavouritePlay played(String uri) {
        return new FavouritePlay(Kind.PLAYED, uri);
    }

    @Override
    public String toString() {
        return "FavouritePlay[kind=" + kind + "]";
    }
}
