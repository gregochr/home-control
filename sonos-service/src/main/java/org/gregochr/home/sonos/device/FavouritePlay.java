package org.gregochr.home.sonos.device;

import java.util.Objects;

/**
 * What a favourite's play came to when no call failed. The favourite's own URI can carry a music-service token, so
 * {@link #toString()} does not show it.
 *
 * @param kind what happened
 * @param uri the media URI now playing: the favourite's own, whether it was loaded directly or queued (the
 *     coordinator's AVTransport URI is then its queue), or null unless {@link Kind#PLAYED}. A relayed play names the
 *     favourite's own URI too, which is what state maps the relay address back to
 * @param relayedFrom the favourite as the browse listed it, when the speaker was given the relay address; else null
 * @param missedRelay whether the relay address failed and the favourite was then played directly
 */
public record FavouritePlay(Kind kind, String uri, Favourite relayedFrom, boolean missedRelay) {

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
     * A result that did not go through the relay.
     *
     * @param kind what happened
     * @param uri the media URI, or null
     */
    public FavouritePlay(Kind kind, String uri) {
        this(kind, uri, null, false);
    }

    /** Whether the speaker was given the relay address. */
    public boolean relayed() {
        return relayedFrom != null;
    }

    /**
     * The favourite is playing.
     *
     * @param uri the media URI now playing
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
