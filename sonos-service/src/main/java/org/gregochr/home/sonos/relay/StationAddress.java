package org.gregochr.home.sonos.relay;

import java.util.Objects;

/**
 * The address a station is fetched from. It may hold a token, so it is a secret: it is never shown, logged or put in
 * a message.
 *
 * @param url the {@code http} or {@code https} address
 */
public record StationAddress(String url) {

    /**
     * Checks the address is present.
     *
     * @throws NullPointerException if the address is null
     */
    public StationAddress {
        Objects.requireNonNull(url, "url");
    }

    @Override
    public String toString() {
        return "StationAddress[redacted]";
    }
}
