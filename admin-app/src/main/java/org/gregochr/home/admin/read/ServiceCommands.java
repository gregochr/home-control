package org.gregochr.home.admin.read;

import java.util.List;
import java.util.Objects;

/**
 * What one service gave for the Commands page, one {@link Read} each, so a part that fails costs only itself.
 *
 * @param outcomes the service's recent outcomes in its own order, newest first, with the client and resource filters
 *     already applied by the service; missing when the page did not ask for this service's section
 * @param state the service's state, for the resources with a command in flight
 * @param status the service's status resource, for its health card
 * @param health the service's {@code /actuator/health}
 * @param <S> the type of the service's state
 * @param <T> the type of the service's status
 */
public record ServiceCommands<S, T>(Read<List<Outcome>> outcomes, Read<S> state, Read<T> status, Read<Health> health) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public ServiceCommands {
        Objects.requireNonNull(outcomes, "outcomes");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(health, "health");
    }
}
