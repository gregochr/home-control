package org.gregochr.home.deck.deck;

import org.gregochr.home.deck.events.LinkState;
import org.gregochr.home.deck.events.ServiceName;

/** Says what the adapter's own stream to a service looks like right now. */
@FunctionalInterface
public interface LinkSource {

    /**
     * Reads a stream's link state.
     *
     * @param service the service
     * @return the state now
     */
    LinkState link(ServiceName service);
}
