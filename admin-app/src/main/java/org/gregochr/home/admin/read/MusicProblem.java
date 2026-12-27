package org.gregochr.home.admin.read;

import java.util.Objects;

/**
 * One thing wrong with the list file.
 *
 * @param line the line it is on, or 0 where the whole file is wrong
 * @param key the entry's key, or empty
 * @param reason the service's reason, one of a fixed list
 */
public record MusicProblem(int line, String key, String reason) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a text is null
     */
    public MusicProblem {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(reason, "reason");
    }
}
