package org.gregochr.home.admin.read;

import java.util.List;
import java.util.Objects;

/**
 * How the list stands, from {@code library/home}.
 *
 * @param list {@code ok}, {@code stale}, {@code incomplete}, or whatever else the service said; empty when unknown
 * @param problems what is wrong with the file, in the service's order
 */
public record MusicLibrary(String list, List<MusicProblem> problems) {

    /**
     * Checks and copies the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public MusicLibrary {
        Objects.requireNonNull(list, "list");
        problems = List.copyOf(problems);
    }
}
