package org.gregochr.home.sonos.device;

import java.util.Objects;

/**
 * What one request to an outside host came to (ADR-0034): a result the art layer settles, or a redirect it may
 * follow once. Only {@link OutsideArtSource} returns it; a speaker's fetch still answers with an {@link ArtResult}
 * alone, so a speaker's 3xx can never be followed.
 */
public sealed interface Fetched {

    /**
     * The request is over: an image, or why there is none.
     *
     * @param result what it came to
     */
    record Done(ArtResult result) implements Fetched {

        /**
         * Checks the result.
         *
         * @throws NullPointerException if it is null
         */
        public Done {
            Objects.requireNonNull(result, "result");
        }
    }

    /**
     * The host answered 301, 302, 303, 307 or 308 with exactly one {@code Location}. The value is the host's own
     * text, unchecked: the caller decides whether it may be followed, and it is never cached, logged or shown.
     *
     * @param location the raw {@code Location} header value
     */
    record Moved(String location) implements Fetched {

        /**
         * Checks the location.
         *
         * @throws NullPointerException if it is null
         */
        public Moved {
            Objects.requireNonNull(location, "location");
        }

        @Override
        public String toString() {
            return "Moved[redacted]";
        }
    }
}
