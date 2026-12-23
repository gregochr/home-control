package org.gregochr.home.sonos.device;

import java.util.Objects;

/**
 * Where a favourite's play goes through the relay: the relay address, if the favourite still has the URI the station
 * was learned from. Neither is ever shown.
 *
 * @param favouriteUri the favourite's URI as it was when its station was learned
 * @param relayUri the relay address the speaker is given in its place
 */
public record RelaySource(String favouriteUri, String relayUri) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public RelaySource {
        Objects.requireNonNull(favouriteUri, "favouriteUri");
        Objects.requireNonNull(relayUri, "relayUri");
    }

    @Override
    public String toString() {
        return "RelaySource[redacted]";
    }
}
