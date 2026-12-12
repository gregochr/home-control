package org.gregochr.home.sonos.testing;

import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Small values the tests build: request bodies and what a speaker reports. */
public final class Bodies {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private Bodies() {
    }

    /** Parses JSON text. */
    public static JsonNode json(String text) {
        return MAPPER.readTree(text);
    }

    /** {@code {"volume": n}}. */
    public static JsonNode value(int volume) {
        return json("{\"volume\":" + volume + "}");
    }

    /** A report that says only whether the output is fixed. */
    public static PlayerReport fixed(boolean fixed) {
        return new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, null, null, fixed);
    }

    /** A report of a volume. */
    public static PlayerReport volume(int volume) {
        return new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, volume, null, null);
    }

    /** A report that says only whether the player is muted. */
    public static PlayerReport muted(boolean muted) {
        return new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, null, muted, null);
    }

    /** A report of a transport state. */
    public static PlayerReport transport(TransportState state) {
        return new PlayerReport(state, null, null, null, null, null, TrackState.ABSENT, null, null, null);
    }
}
