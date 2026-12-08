package org.gregochr.home.sonos.device;

import org.gregochr.home.platform.core.naming.DeviceIds;

/** The opaque id of a favourite, which a pin and the catalogue name and a play finds it by. */
public final class FavouriteIds {

    private static final String PREFIX = "sonos:fv:";

    private FavouriteIds() {
    }

    /**
     * Hashes a favourite's item id.
     *
     * @param itemId the {@code id} of its item in {@code FV:2}
     * @return 16 lower-case hex characters
     */
    public static String of(String itemId) {
        return DeviceIds.of(PREFIX, itemId);
    }
}
