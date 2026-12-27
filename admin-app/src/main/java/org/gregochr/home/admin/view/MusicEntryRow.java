package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One entry of the list, as the page shows it.
 *
 * @param entryName its name
 * @param entryKey its key
 * @param entryItem its provider, type and id
 * @param entryShuffle whether it is shuffled, in words
 * @param entryArtist the artist, or a dash
 */
public record MusicEntryRow(String entryName, String entryKey, String entryItem, String entryShuffle,
        String entryArtist) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public MusicEntryRow {
        Objects.requireNonNull(entryName, "entryName");
        Objects.requireNonNull(entryKey, "entryKey");
        Objects.requireNonNull(entryItem, "entryItem");
        Objects.requireNonNull(entryShuffle, "entryShuffle");
        Objects.requireNonNull(entryArtist, "entryArtist");
    }

    @Override
    public String toString() {
        return "MusicEntryRow[" + entryKey + "]";
    }
}
