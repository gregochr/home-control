package org.gregochr.home.platform.core.command;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The identity of one accepted command. New IDs come from a {@code Supplier<UUID>} seam, so tests are repeatable.
 *
 * @param value the UUID
 */
public record CommandId(UUID value) {

    /**
     * Wraps a UUID.
     *
     * @throws NullPointerException if the UUID is null
     */
    public CommandId {
        Objects.requireNonNull(value, "command id");
    }

    /**
     * Parses the canonical lowercase form, the only one the API ever hands out.
     *
     * @param text the text from a URL
     * @return the ID, or empty if the text is not a canonical UUID
     */
    public static Optional<CommandId> parse(String text) {
        if (text == null || text.length() != 36) {
            return Optional.empty();
        }
        try {
            UUID parsed = UUID.fromString(text);
            return parsed.toString().equals(text) ? Optional.of(new CommandId(parsed)) : Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
