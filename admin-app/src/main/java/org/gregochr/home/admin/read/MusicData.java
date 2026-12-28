package org.gregochr.home.admin.read;

import java.util.List;
import java.util.Objects;

/**
 * What the Music page reads of music-service.
 *
 * @param library how the list stands, from {@code library/home}
 * @param catalogue the list and what can be searched
 * @param stations the stations sonos-service can play
 * @param search the search's answer; {@link CommandsReads#NOT_READ} when no search was made
 */
public record MusicData(Read<MusicLibrary> library, Read<MusicCatalogue> catalogue, Read<List<MusicResult>> search,
        Read<List<MusicStation>> stations) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public MusicData {
        Objects.requireNonNull(library, "library");
        Objects.requireNonNull(catalogue, "catalogue");
        Objects.requireNonNull(search, "search");
        Objects.requireNonNull(stations, "stations");
    }
}
