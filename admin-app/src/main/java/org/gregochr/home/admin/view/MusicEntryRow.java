package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One entry of the list, as the page shows it.
 *
 * @param entryName its name
 * @param entryKey its key
 * @param entryKind its provider and type
 * @param entryId its id
 * @param entryShuffle whether it is shuffled, in words
 * @param entryArtist the artist, or a dash
 */
public record MusicEntryRow(String entryName, String entryKey, String entryKind, String entryId,
        String entryShuffle, String entryArtist) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public MusicEntryRow {
        Objects.requireNonNull(entryName, "entryName");
        Objects.requireNonNull(entryKey, "entryKey");
        Objects.requireNonNull(entryKind, "entryKind");
        Objects.requireNonNull(entryId, "entryId");
        Objects.requireNonNull(entryShuffle, "entryShuffle");
        Objects.requireNonNull(entryArtist, "entryArtist");
    }

    @Override
    public String toString() {
        return "MusicEntryRow[" + entryKey + "]";
    }
}
