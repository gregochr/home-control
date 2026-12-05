package org.gregochr.home.platform.core;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The stable key a client uses to name a configured resource, such as the room key {@code lounge} or the scene
 * key {@code movie}.
 *
 * <p>Keys appear in URL paths ({@code /v1/rooms/lounge/play}) and in Companion variable names
 * ({@code sonos_lounge_playing}), so they are restricted to what is safe in both: a lowercase letter followed by
 * up to 31 lowercase letters, digits or underscores. The display name a device uses ("Living Room") is mapped to
 * a key in configuration and never appears in an API path.
 *
 * @param value the key, already validated
 */
public record ResourceKey(String value) {

    /** The longest key accepted, in characters. */
    public static final int MAX_LENGTH = 32;

    private static final Pattern FORMAT = Pattern.compile("[a-z][a-z0-9_]{0," + (MAX_LENGTH - 1) + "}");

    /**
     * Validates the key.
     *
     * @throws NullPointerException if {@code value} is null
     * @throws IllegalArgumentException if {@code value} is not a valid key
     */
    public ResourceKey {
        Objects.requireNonNull(value, "resource key");
        if (!FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid resource key '" + value + "': use a lowercase letter, "
                + "then up to " + (MAX_LENGTH - 1) + " lowercase letters, digits or underscores");
        }
    }

    /**
     * Returns a key for {@code value}, validating it.
     *
     * @param value the candidate key
     * @return the key
     * @throws IllegalArgumentException if {@code value} is not a valid key
     */
    public static ResourceKey of(String value) {
        return new ResourceKey(value);
    }

    /**
     * Tells whether {@code value} would make a valid key, without throwing.
     *
     * @param value the candidate key, possibly null
     * @return {@code true} if {@link #of(String)} would accept it
     */
    public static boolean isValid(String value) {
        return value != null && FORMAT.matcher(value).matches();
    }

    @Override
    public String toString() {
        return value;
    }
}
