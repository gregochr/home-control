package org.gregochr.home.sonos.device;

import java.util.Objects;

/**
 * What an outside art reference names: a path on a public host, always over {@code https} on port 443. Kept apart
 * from the speaker targets of {@link ArtShape}: it is fetched under other rules (ADR-0032).
 *
 * @param host the host
 * @param path the path and query
 */
public record OutsideTarget(OutsideHost host, OutsidePath path) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public OutsideTarget {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(path, "path");
    }
}
