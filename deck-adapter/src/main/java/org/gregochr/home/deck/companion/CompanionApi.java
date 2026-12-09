package org.gregochr.home.deck.companion;

import org.gregochr.home.platform.core.time.Deadline;

/** The one thing the adapter asks of Companion: set a custom variable's value. */
@FunctionalInterface
public interface CompanionApi {

    /**
     * Sets a custom variable.
     *
     * @param name the variable's name, {@code [a-z0-9_]} only
     * @param value the new value, possibly empty
     * @param deadline when the whole exchange, body included, must be over
     * @return what came of it; it never throws for a failure of the exchange
     */
    PushResult set(String name, String value, Deadline deadline);
}
