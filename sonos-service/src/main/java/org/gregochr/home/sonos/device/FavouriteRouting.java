package org.gregochr.home.sonos.device;

import java.util.Set;

/**
 * How a favourite is played (docs/STEP-4.md, "Favourites"): decided from its {@code r:type} and the scheme of its
 * {@code res} URI, always on the coordinator. A scheme matches exactly, the whole text up to and including the
 * colon, from two explicit lists, so a scheme that only starts like a listed one ({@code x-sonosapi-hls-static:}
 * against {@code x-sonosapi-hls:}) takes its own route. Pure: it is also what the catalogue's {@code playable}
 * means.
 */
public final class FavouriteRouting {

    private static final Set<String> DIRECT = Set.of("x-sonosapi-stream:", "x-sonosapi-radio:", "x-sonosapi-hls:",
        "x-rincon-mp3radio:", "aac:", "hls-radio:", "x-rincon-stream:", "x-sonos-htastream:");
    private static final Set<String> QUEUED = Set.of("x-rincon-cpcontainer:", "x-rincon-playlist:",
        "x-sonosapi-hls-static:", "x-sonosprog-http:", "x-sonos-http:", "x-sonos-spotify:", "x-file-cifs:");
    private static final String SAVED_QUEUES = "file:///jffs/settings/savedqueues.rsq#";
    private static final String CONTAINER_CLASS = "object.container";
    private static final String CONTAINER_URI = "x-rincon-cpcontainer:";

    private FavouriteRouting() {
    }

    /** How to play a favourite. A route's {@code toString} shows neither the URI nor the metadata. */
    public sealed interface Route {

        /**
         * Load the URI and its metadata, then play.
         *
         * @param uri the favourite's URI
         * @param metadata its {@code r:resMD}, or null
         */
        record Direct(String uri, String metadata) implements Route {

            @Override
            public String toString() {
                return "Direct";
            }
        }

        /**
         * Append the URI to the queue, load the queue, seek to the added track, then play.
         *
         * @param uri the URI to append
         * @param metadata its metadata, or null
         */
        record Queued(String uri, String metadata) implements Route {

            @Override
            public String toString() {
                return "Queued";
            }
        }

        /** There is no way to play it: nothing is ever sent. */
        record None() implements Route {
        }
    }

    /**
     * Decides the route.
     *
     * @param favourite the favourite
     * @return where it goes; {@link Route.None} for a shortcut, metadata that cannot be read (so its class is
     *     unknown), a favourite with nothing to play and an unknown scheme
     */
    public static Route of(Favourite favourite) {
        if (favourite.type() == FavouriteType.SHORTCUT || favourite.metadata() != null
            && favourite.metadataClass() == null) {
            return new Route.None();
        }
        String uri = favourite.uri();
        if (uri == null || uri.isBlank()) {
            return withoutUri(favourite);
        }
        String scheme = uri.substring(0, uri.indexOf(':') + 1);
        if (DIRECT.contains(scheme)) {
            return new Route.Direct(uri, favourite.metadata());
        }
        if (QUEUED.contains(scheme) || uri.startsWith(SAVED_QUEUES)) {
            return new Route.Queued(uri, favourite.metadata());
        }
        return new Route.None();
    }

    /**
     * The provisional route for a favourite with no {@code res} (spike C3): a container of a music service goes
     * through the queue as {@code x-rincon-cpcontainer:<item id of its metadata>}, with its metadata. Hardware check
     * 11 confirms or replaces it.
     */
    /**
     * The address a favourite plays from once loaded: its route's own (one with no {@code res} is queued through a
     * synthesised container address), else its raw {@code res}.
     *
     * @param favourite the favourite
     * @return the address, or null if it has none
     */
    public static String loadedUri(Favourite favourite) {
        return switch (of(favourite)) {
            case Route.Direct direct -> direct.uri();
            case Route.Queued queued -> queued.uri();
            case Route.None _ -> favourite.uri();
        };
    }

    private static Route withoutUri(Favourite favourite) {
        String itemId = favourite.metadataItemId();
        String metadataClass = favourite.metadataClass();
        boolean container = metadataClass != null && metadataClass.startsWith(CONTAINER_CLASS);
        if (!container || itemId == null || itemId.isBlank()) {
            return new Route.None();
        }
        return new Route.Queued(CONTAINER_URI + itemId, favourite.metadata());
    }
}
