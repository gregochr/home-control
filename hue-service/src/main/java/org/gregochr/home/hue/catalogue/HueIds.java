package org.gregochr.home.hue.catalogue;

import org.gregochr.home.platform.core.naming.DeviceIds;

/**
 * The opaque {@code id} a resource shows in state and in the catalogue: {@link DeviceIds} over {@code "hue:"} and the
 * Hue resource id. The raw Hue UUID is never shown (PLAN 3.5), and a pin names this id.
 */
public final class HueIds {

    private static final String PREFIX = "hue:";

    private HueIds() {
    }

    /**
     * Hashes a Hue resource id.
     *
     * @param hueId the bridge's id for the resource
     * @return 16 lower-case hex characters
     */
    public static String of(String hueId) {
        return DeviceIds.of(PREFIX, hueId);
    }

    /**
     * Tells whether a text is a well-formed id (16 lower-case hex characters).
     *
     * @param text the candidate
     * @return true if it is
     */
    public static boolean isValid(String text) {
        return DeviceIds.isValid(text);
    }
}
