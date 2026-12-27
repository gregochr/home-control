package org.gregochr.home.admin.read;

import java.util.Objects;

/**
 * What the Commands page's health cards read of music-service: it takes no commands, so there is nothing else.
 *
 * @param health its health, and whether it is set up here at all
 * @param library how the list stands
 */
public record MusicStatusReads(MusicHealth health, Read<MusicLibrary> library) {

    /** A music service the owner has not set up here. */
    public static final MusicStatusReads NONE = new MusicStatusReads(MusicHealth.NONE,
        new Read.Missing<>(MusicHealth.NOT_CONFIGURED));

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public MusicStatusReads {
        Objects.requireNonNull(health, "health");
        Objects.requireNonNull(library, "library");
    }
}
