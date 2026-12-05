package org.gregochr.home.platform.core;

import java.util.Objects;

/**
 * The kind of a resource, the first segment of its path: {@code rooms}, {@code zones}, {@code scenes} or
 * {@code bridge}. It follows the same format rules as {@link ResourceKey}, because it appears in the same URL
 * paths.
 *
 * @param value the kind, already validated
 */
public record ResourceKind(String value) {

    /**
     * Validates the kind.
     *
     * @throws NullPointerException if {@code value} is null
     * @throws IllegalArgumentException if {@code value} is not a valid kind
     */
    public ResourceKind {
        Objects.requireNonNull(value, "resource kind");
        if (!ResourceKey.isValid(value)) {
            throw new IllegalArgumentException("Invalid resource kind '" + value + "': use a lowercase letter, "
                + "then up to " + (ResourceKey.MAX_LENGTH - 1) + " lowercase letters, digits or underscores");
        }
    }

    /**
     * Returns a kind for {@code value}, validating it.
     *
     * @param value the candidate kind
     * @return the kind
     * @throws IllegalArgumentException if {@code value} is not a valid kind
     */
    public static ResourceKind of(String value) {
        return new ResourceKind(value);
    }

    /**
     * Tells whether {@code value} would make a valid kind, without throwing.
     *
     * @param value the candidate kind, possibly null
     * @return {@code true} if {@link #of(String)} would accept it
     */
    public static boolean isValid(String value) {
        return ResourceKey.isValid(value);
    }

    @Override
    public String toString() {
        return value;
    }
}
