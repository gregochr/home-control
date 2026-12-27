package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One answer of a search, with the lines that add it to the list.
 *
 * @param resultName its name, or what to say when it has none
 * @param resultArtist the artist, or empty
 * @param resultHasArtist whether there is an artist
 * @param resultYaml the lines to copy
 */
public record MusicResultRow(String resultName, String resultArtist, boolean resultHasArtist, String resultYaml) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a text is null
     */
    public MusicResultRow {
        Objects.requireNonNull(resultName, "resultName");
        Objects.requireNonNull(resultArtist, "resultArtist");
        Objects.requireNonNull(resultYaml, "resultYaml");
    }

    @Override
    public String toString() {
        return "MusicResultRow[]";
    }
}
