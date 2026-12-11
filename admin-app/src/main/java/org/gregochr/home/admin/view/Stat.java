package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One number of the stats row.
 *
 * @param statLabel what it counts
 * @param statValue the count, or {@code -} when the service that would give it could not be read
 */
public record Stat(String statLabel, String statValue) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public Stat {
        Objects.requireNonNull(statLabel, "statLabel");
        Objects.requireNonNull(statValue, "statValue");
    }
}
