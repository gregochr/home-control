package org.gregochr.home.admin.client;

import java.util.Objects;

/**
 * The two clients of music-service: a search may wait its turn and then on Apple, so it has longer than a read.
 *
 * @param reads for the state, the catalogue and the health
 * @param search for the search alone
 */
public record MusicClients(ServiceClient reads, ServiceClient search) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a client is null
     */
    public MusicClients {
        Objects.requireNonNull(reads, "reads");
        Objects.requireNonNull(search, "search");
    }
}
