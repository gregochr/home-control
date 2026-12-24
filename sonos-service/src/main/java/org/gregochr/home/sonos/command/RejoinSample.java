package org.gregochr.home.sonos.command;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.room.RelayKey;

/**
 * What a speaker was last seen to play on the relay (docs/STEP-11.md 11.2).
 *
 * @param favouriteId the favourite this service played there
 * @param uri the favourite's own URI
 * @param key the favourite and the version the relay address named
 * @param station the station it was given
 * @param playNumber the number of the play, the last command counted for the speaker then
 * @param room the key its room had
 * @param at the ticker reading it was seen playing
 */
record RejoinSample(String favouriteId, String uri, RelayKey key, RelayStation station, long playNumber,
                    ResourceKey room, long at) {

    @Override
    public String toString() {
        return "RejoinSample[redacted]";
    }
}
