package org.gregochr.home.sonos.device;

import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

import org.gregochr.home.platform.core.naming.DeviceIds;

/**
 * A player's RINCON id. It never leaves the service: it is never printed, and the outside world sees only
 * {@link #hashed()}.
 *
 * @param uuid the id, such as {@code RINCON_} followed by the player's hardware part
 */
public record PlayerId(String uuid) {

    private static final Pattern FORMAT = Pattern.compile("RINCON_[0-9A-Za-z]{1,40}");

    /**
     * Checks the id.
     *
     * @throws NullPointerException if the id is null
     * @throws IllegalArgumentException if it is not a RINCON id
     */
    public PlayerId {
        Objects.requireNonNull(uuid, "uuid");
        if (!FORMAT.matcher(uuid).matches()) {
            throw new IllegalArgumentException("Not a player id");
        }
    }

    /**
     * Reads an id from untrusted text.
     *
     * @param text the text a speaker sent
     * @return the id, or empty if the text is not a RINCON id
     */
    public static Optional<PlayerId> parse(String text) {
        if (text == null || !FORMAT.matcher(text).matches()) {
            return Optional.empty();
        }
        return Optional.of(new PlayerId(text));
    }

    /**
     * The opaque id the service shows and logs: 16 hex characters derived from this id.
     *
     * @return the hashed id
     */
    public String hashed() {
        return DeviceIds.of("sonos:", uuid);
    }

    @Override
    public String toString() {
        return "PlayerId[redacted]";
    }
}
