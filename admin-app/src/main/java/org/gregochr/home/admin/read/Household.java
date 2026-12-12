package org.gregochr.home.admin.read;

import java.util.Objects;

/**
 * One Sonos household a service found.
 *
 * @param id its hashed id, a well-formed one
 * @param players how many players it has, known only for the household that is followed, otherwise null
 * @param chosen whether it is the household the service follows
 */
public record Household(String id, Integer players, boolean chosen) {

    /**
     * Checks the id.
     *
     * @throws NullPointerException if the id is null
     */
    public Household {
        Objects.requireNonNull(id, "id");
    }
}
