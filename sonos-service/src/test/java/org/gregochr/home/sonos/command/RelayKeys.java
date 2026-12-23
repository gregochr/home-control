package org.gregochr.home.sonos.command;

import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.room.RelayKey;

/** The keys of the rig's favourites. */
final class RelayKeys {

    private RelayKeys() {
    }

    /** The favourite, in the version that is listed. */
    static RelayKey listed() {
        return RelayKey.of(RelayRig.id(), RelayRig.URI);
    }

    /** The other favourite. */
    static RelayKey other() {
        return RelayKey.of(FavouriteIds.of(RelayRig.OTHER), RelayRig.OTHER_URI);
    }
}
