package org.gregochr.home.sonos.testing;

import org.gregochr.home.sonos.room.StationIds;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.relay.StationAddress;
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

    /** The favourite's station is learned for another URI: nothing serves the address of the old one. */
    public static void replaced(RelayDirectory directory, String favouriteId) {
        directory.learn(favouriteId, "x-sonosapi-stream:s999999",
            new StationAddress("https://stream.example.com/replaced"));
    }

    public static void stale(RelayDirectory directory, String favouriteId) {
        directory.stale(StationIds.of(favouriteId, null), of(directory, favouriteId));
    }

    private static RelayStation of(RelayDirectory directory, String favouriteId) {
        return directory.station(StationIds.of(favouriteId, null)).orElse(null);
    }
}
