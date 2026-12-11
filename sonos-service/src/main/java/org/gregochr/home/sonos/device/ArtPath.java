package org.gregochr.home.sonos.device;

import java.util.Objects;

/**
 * A path (and query) on a speaker that the art rules allow to be fetched. It can only be made by
 * {@link ArtShape}, so a value of this type has passed every shape rule; its text is never shown.
 *
 * @param value the path, starting with {@code /getaa?}, with its query
 */
public record ArtPath(String value) {

    /**
     * Checks the path against the shape rules.
     *
     * @throws NullPointerException if the value is null
     * @throws IllegalArgumentException if the value breaks a rule of {@link ArtShape#path(String)}
     */
    public ArtPath {
        Objects.requireNonNull(value, "value");
        if (!ArtShape.acceptablePath(value)) {
            throw new IllegalArgumentException("Not an art path");
        }
    }

    @Override
    public String toString() {
        return "ArtPath[redacted]";
    }
}
