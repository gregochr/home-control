package org.gregochr.home.admin.read;

import java.util.Objects;

/**
 * music-service's health, for the sidebar's dot, as the deck adapter's is read.
 *
 * @param configured whether the owner left {@code admin.music-url} set
 * @param health what its {@code /actuator/health} said; {@link #NOT_CONFIGURED} when it is not set
 */
public record MusicHealth(boolean configured, Read<Health> health) {

    /** The reason of every music read when {@code admin.music-url} is blank. */
    public static final String NOT_CONFIGURED = "not configured";

    /** The health of a music service the owner has not set up here. */
    public static final MusicHealth NONE = new MusicHealth(false, new Read.Missing<>(NOT_CONFIGURED));

    /**
     * Checks the read.
     *
     * @throws NullPointerException if the read is null
     */
    public MusicHealth {
        Objects.requireNonNull(health, "health");
    }
}
