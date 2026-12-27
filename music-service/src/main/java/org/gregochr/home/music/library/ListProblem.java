package org.gregochr.home.music.library;

import java.util.Objects;

/**
 * One thing wrong with the list file.
 *
 * @param line the line it is on, from 1, or null where the whole file is wrong
 * @param key the entry's key, or null where it is not one entry's or the key itself is not valid
 * @param reason the reason, one of a fixed list
 */
public record ListProblem(Integer line, String key, String reason) {

    /**
     * Checks the reason.
     *
     * @throws NullPointerException if the reason is null
     */
    public ListProblem {
        Objects.requireNonNull(reason, "reason");
    }

    static ListProblem of(Integer line, String key, ProblemReason reason) {
        return new ListProblem(line, key, reason.label());
    }

    static ListProblem file(ProblemReason reason) {
        return of(null, null, reason);
    }
}
