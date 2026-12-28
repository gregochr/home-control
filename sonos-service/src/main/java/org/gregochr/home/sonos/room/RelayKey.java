package org.gregochr.home.sonos.room;

import org.gregochr.home.platform.core.naming.DeviceIds;
import org.gregochr.home.sonos.device.GlobalPlayer;

/**
 * What a relay address names (docs/STEP-11.md 3.6): a favourite, and which version of it, by its own URI. Two rooms of
 * one favourite can hold two versions, when the favourite was edited between their moves. The version is a hash of the
 * URI and not a counter, so that an address from an earlier run never matches another version by accident.
 *
 * <p>A station played by its number, with no favourite, is named by the number and has no version: the number says all
 * there is to say of it.
 *
 * @param favouriteId the favourite's hashed id, or a station's number
 * @param version 16 hex characters: a hash of the favourite's own URI; empty for a station's number
 */
public record RelayKey(String favouriteId, String version) {

    private static final String PREFIX = "sonos:fv-uri:";

    /**
     * The key of a favourite as it is now.
     *
     * @param favouriteId the favourite's hashed id
     * @param favouriteUri the favourite's own URI
     * @return the key
     */
    public static RelayKey of(String favouriteId, String favouriteUri) {
        return new RelayKey(favouriteId,
            GlobalPlayer.isNumber(favouriteId) ? "" : DeviceIds.of(PREFIX, favouriteUri));
    }

    @Override
    public String toString() {
        return "RelayKey[redacted]";
    }
}
