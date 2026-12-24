package org.gregochr.home.sonos.command;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.room.RelayKey;

/**
 * What a speaker was last seen to play on the relay (docs/STEP-11.md 11.2).
 *
 * @param key the favourite and the version the relay address named
 * @param station the station it was given
 * @param room the key its room had
 * @param at the ticker reading it was seen playing
 */
record RejoinSample(RelayKey key, RelayStation station, ResourceKey room, long at) {

    @Override
    public String toString() {
        return "RejoinSample[redacted]";
    }
}
