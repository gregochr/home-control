package org.gregochr.home.admin.read;

import java.util.Objects;

/**
 * A radio station sonos-service can play by its number, as one of the household's favourites names it.
 *
 * @param id the station's id, {@code global_svc_<n>}
 * @param name the favourite's name, or empty
 */
public record MusicStation(String id, String name) {

    /**
     * Checks the parts.
     *
     * @param id the station's id
     * @param name the favourite's name
     */
    public MusicStation {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
    }

    @Override
    public String toString() {
        return "MusicStation[]";
    }
}
