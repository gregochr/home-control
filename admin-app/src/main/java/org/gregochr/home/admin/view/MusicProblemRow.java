package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One problem in the list file, in plain words.
 *
 * @param probWhere the line, or the whole file
 * @param probKey the entry's key, or empty
 * @param probText what is wrong
 */
public record MusicProblemRow(String probWhere, String probKey, String probText) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public MusicProblemRow {
        Objects.requireNonNull(probWhere, "probWhere");
        Objects.requireNonNull(probKey, "probKey");
        Objects.requireNonNull(probText, "probText");
    }
}
