package org.gregochr.home.deck.deck;

import java.util.Map;

/** Takes the values the deck should show. It must not block: it is called from a stream's thread. */
@FunctionalInterface
public interface VariableSink {

    /**
     * Offers the latest value of some variables; a value the sink already has is a no-op.
     *
     * @param values the new values by variable name
     */
    void offer(Map<String, String> values);
}
