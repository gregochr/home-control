package org.gregochr.home.sonos.device;

import java.net.InetAddress;
import java.util.Objects;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * The one way the art layer reaches an outside host (ADR-0032). It is a port, like {@link ArtSource}: the
 * implementation owns every rule about where it may connect (public, off-host, off-link, pinned) and how the exchange
 * is made, so the {@code art} layer holds none and cannot bypass them. It takes two steps so the layer can look the
 * name up before it takes a fetch slot: a resolver that never answers must not starve speaker art.
 */
public interface OutsideArtSource {

    /** What looking a host up came to. */
    sealed interface Resolution {

        /**
         * Every address was allowed; the fetch goes to this one.
         *
         * @param address the pinned address
         */
        record Pinned(InetAddress address) implements Resolution {

            /**
             * Checks the address.
             *
             * @throws NullPointerException if it is null
             */
            public Pinned {
                Objects.requireNonNull(address, "address");
            }

            @Override
            public String toString() {
                return "Pinned[redacted]";
            }
        }

        /**
         * The name cannot be fetched from.
         *
         * @param result why: refused, busy, timed out or interrupted
         */
        record Failed(ArtResult result) implements Resolution {

            /**
             * Checks the result.
             *
             * @throws NullPointerException if it is null
             */
            public Failed {
                Objects.requireNonNull(result, "result");
            }
        }
    }

    /**
     * Resolves a host and judges every address it returns.
     *
     * @param host the host
     * @param deadline when the lookup must be over
     * @return the address to use, or why there is none; never throws
     */
    Resolution resolve(OutsideHost host, Deadline deadline);

    /**
     * Fetches an image from the address a lookup pinned.
     *
     * @param target the host and path, which have passed the outside rules
     * @param pinned the checked address
     * @param deadline when the fetch must be over
     * @return what came of it, or the redirect the host answered with, which the caller may follow once (ADR-0034);
     *     never throws for a failure of the host
     */
    Fetched fetch(OutsideTarget target, Resolution.Pinned pinned, Deadline deadline);
}
