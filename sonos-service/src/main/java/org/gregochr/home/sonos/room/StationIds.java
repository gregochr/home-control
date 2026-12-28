package org.gregochr.home.sonos.room;

import java.util.Optional;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.sonos.device.GlobalPlayer;

/**
 * Makes station identities (docs/STEP-12B.md section 3): a Global Player station's number ({@code global_svc_<n>}),
 * which every favourite of it shares, or for any other station the favourite's own hashed id (16 hex characters, so
 * the two never meet).
 */
public final class StationIds {

    private StationIds() {
    }

    /**
     * The identity of the station a favourite plays.
     *
     * @param favouriteId the favourite's hashed id, or the number of a station played with no favourite
     * @param favouriteUri the favourite's own URI, or null if not known
     * @return the station's identity
     */
    public static StationId of(String favouriteId, String favouriteUri) {
        Optional<String> station = GlobalPlayer.isNumber(favouriteId) ? Optional.of(favouriteId)
            : GlobalPlayer.read(favouriteUri).map(MusicItem::id);
        return new StationId(station.orElse(favouriteId), station.isPresent());
    }

    /**
     * What a note about a station is kept under, so that the favourites of one station share it: the station's own
     * identity when it has one, else the favourite's version, as before.
     *
     * @param favouriteId the favourite's hashed id
     * @param favouriteUri the favourite's own URI
     * @return the key of the note
     */
    public static NoteKey noteKey(String favouriteId, String favouriteUri) {
        StationId station = of(favouriteId, favouriteUri);
        return station.shared() ? new NoteKey(station.value(), "")
            : new NoteKey(favouriteId, RelayKey.of(favouriteId, favouriteUri).version());
    }
}
