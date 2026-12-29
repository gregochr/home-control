package org.gregochr.home.sonos.device;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Where a favourite's play goes through the relay: the relay address, if the favourite still has the URI the station
 * was learned from. Neither is ever shown.
 *
 * @param favouriteUri the favourite's URI as it was when its station was learned
 * @param relayUri the relay address the speaker is given in its place
 * @param missed told just before the favourite's own URI is sent instead, with the failure of the relay's address, or
 *     null if the relay's address was never sent
 */
public record RelaySource(String favouriteUri, String relayUri, Consumer<CallResult.Failure<?>> missed) {

    private static final Consumer<CallResult.Failure<?>> UNHEARD = failure -> {
    };

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public RelaySource {
        Objects.requireNonNull(favouriteUri, "favouriteUri");
        Objects.requireNonNull(relayUri, "relayUri");
        Objects.requireNonNull(missed, "missed");
    }

    /**
     * A source nothing is told of.
     *
     * @param favouriteUri the favourite's URI
     * @param relayUri the relay address
     */
    public RelaySource(String favouriteUri, String relayUri) {
        this(favouriteUri, relayUri, UNHEARD);
    }

    /**
     * The same source, telling of a send of the favourite's own URI.
     *
     * @param listener what is told
     * @return the source
     */
    public RelaySource telling(Consumer<CallResult.Failure<?>> listener) {
        return new RelaySource(favouriteUri, relayUri, listener);
    }

    @Override
    public String toString() {
        return "RelaySource[redacted]";
    }
}
