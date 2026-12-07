package org.gregochr.home.sonos.device;

import org.gregochr.home.platform.core.naming.DeviceIds;

/** The opaque id a household shows in the catalogue and in a pin; the raw household id never leaves the service. */
public final class HouseholdIds {

    private HouseholdIds() {
    }

    /**
     * Hashes a household id.
     *
     * @param household the household id a speaker reported
     * @return 16 hex characters
     */
    public static String hashed(String household) {
        return DeviceIds.of("sonos-household:", household);
    }
}
