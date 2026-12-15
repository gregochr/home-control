package org.gregochr.home.sonos.device;

import java.util.Objects;

/**
 * What a fetch is keyed by in the cache and the slot map: a speaker, or an outside host. Sealed, never a sentinel
 * {@link PlayerId} that a device on the LAN could claim (ADR-0032).
 */
public sealed interface ArtSourceKey {

    /**
     * A speaker.
     *
     * @param id the player
     */
    record Player(PlayerId id) implements ArtSourceKey {

        /**
         * Checks the id.
         *
         * @throws NullPointerException if the id is null
         */
        public Player {
            Objects.requireNonNull(id, "id");
        }
    }

    /**
     * An outside host.
     *
     * @param host the host
     */
    record Host(OutsideHost host) implements ArtSourceKey {

        /**
         * Checks the host.
         *
         * @throws NullPointerException if the host is null
         */
        public Host {
            Objects.requireNonNull(host, "host");
        }
    }
}
