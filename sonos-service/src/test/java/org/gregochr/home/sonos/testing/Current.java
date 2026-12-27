package org.gregochr.home.sonos.testing;

import org.gregochr.home.sonos.room.StationIds;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.room.RelayDirectory;

/** What a test does to the station a favourite has now. */
public final class Current {

    private Current() {
    }

    public static void noAudio(RelayDirectory directory, String favouriteId) {
        directory.noAudio(StationIds.of(favouriteId, null), of(directory, favouriteId));
    }

    public static void unsuitable(RelayDirectory directory, String favouriteId) {
        directory.unsuitable(StationIds.of(favouriteId, null), of(directory, favouriteId));
    }

    public static void forget(RelayDirectory directory, String favouriteId) {
        directory.forget(StationIds.of(favouriteId, null), of(directory, favouriteId));
    }

    public static void stale(RelayDirectory directory, String favouriteId) {
        directory.stale(StationIds.of(favouriteId, null), of(directory, favouriteId));
    }

    private static RelayStation of(RelayDirectory directory, String favouriteId) {
        return directory.station(StationIds.of(favouriteId, null)).orElse(null);
    }
}
