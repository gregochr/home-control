package org.gregochr.home.sonos.device;

import java.util.Objects;

/**
 * A player the household lists as vanished.
 *
 * @param id the player's id
 * @param reason the speaker's reason, cleaned of control characters; {@code sleeping} is a portable asleep
 */
public record VanishedDevice(PlayerId id, String reason) {

    /** The reason a sleeping portable speaker gives. */
    public static final String SLEEPING = "sleeping";

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public VanishedDevice {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(reason, "reason");
    }

    /**
     * Tells whether this is a portable speaker that is asleep, which stays registered and offline.
     *
     * @return true for the reason {@link #SLEEPING}
     */
    public boolean sleeping() {
        return SLEEPING.equals(reason);
    }
}
