package org.gregochr.home.platform.core.command;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The part of a resource's state that a group of commands replaces wholesale, such as {@code lighting} or
 * {@code volume}. Supersession, {@code desired} and settling are all kept per family (docs/PLAN.md section 3.3).
 *
 * @param name a lowercase letter, then up to 31 lowercase letters, digits or hyphens
 */
public record CommandFamily(String name) {

    /** The longest family name. */
    public static final int MAX_LENGTH = 32;

    private static final Pattern FORMAT = Pattern.compile("[a-z][a-z0-9-]{0," + (MAX_LENGTH - 1) + "}");

    /**
     * Validates the name.
     *
     * @throws NullPointerException if the name is null
     * @throws IllegalArgumentException if the name has the wrong format
     */
    public CommandFamily {
        Objects.requireNonNull(name, "family name");
        if (!FORMAT.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid command family '" + name + "': use a lowercase letter, "
                + "then up to " + (MAX_LENGTH - 1) + " lowercase letters, digits or hyphens");
        }
    }

    /**
     * Creates a family.
     *
     * @param name the family name
     * @return the family
     */
    public static CommandFamily of(String name) {
        return new CommandFamily(name);
    }

    @Override
    public String toString() {
        return name;
    }
}
