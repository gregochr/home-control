package org.gregochr.home.admin.read;

import java.util.List;
import java.util.Objects;

/**
 * Everything {@code GET /v1/state} of hue-service holds that the app reads.
 *
 * @param home the bridge's status resource, or {@link HueHome#UNKNOWN}
 * @param groups every room and zone, in the order the state listed them
 */
public record HueState(HueHome home, List<HueGroup> groups) {

    /**
     * Copies the groups.
     *
     * @throws NullPointerException if a part is null
     */
    public HueState {
        groups = List.copyOf(groups);
        Objects.requireNonNull(home, "home");
    }
}
