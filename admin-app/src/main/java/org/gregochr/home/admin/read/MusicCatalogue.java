package org.gregochr.home.admin.read;

import java.util.List;

/**
 * The list as music-service's catalogue gives it.
 *
 * @param entries the entries, in the order of the file
 * @param searchable false only when the catalogue says Apple Music can be searched for nothing, which means
 *     {@code music.country} is not set
 */
public record MusicCatalogue(List<MusicEntry> entries, boolean searchable) {

    /**
     * Copies the list.
     *
     * @throws NullPointerException if the list is null
     */
    public MusicCatalogue {
        entries = List.copyOf(entries);
    }
}
