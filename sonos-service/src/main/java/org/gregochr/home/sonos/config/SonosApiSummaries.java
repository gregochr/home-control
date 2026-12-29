package org.gregochr.home.sonos.config;

import java.util.Map;

import org.gregochr.home.platform.web.openapi.ApiSummaries;

/** The one-line summaries of sonos-service's operations, for the OpenAPI document. */
final class SonosApiSummaries {

    private static final String ROOM = "/v1/rooms/{room}";

    private SonosApiSummaries() {
    }

    static ApiSummaries all() {
        return new ApiSummaries(Map.ofEntries(
            Map.entry("POST " + ROOM + "/play", "Start playing, on the group's coordinator"),
            Map.entry("POST " + ROOM + "/pause", "Pause, on the group's coordinator"),
            Map.entry("POST " + ROOM + "/playpause", "Pause if the group is playing, else play, judged when the "
                + "command runs"),
            Map.entry("POST " + ROOM + "/next", "Skip to the next track"),
            Map.entry("POST " + ROOM + "/previous", "Go back to the previous track"),
            Map.entry("POST " + ROOM + "/volume/up", "Raise the room's volume by one step, never above its cap"),
            Map.entry("POST " + ROOM + "/volume/down", "Lower the room's volume by one step, never below zero"),
            Map.entry("POST " + ROOM + "/mute", "Mute the room's own speaker; the rest of its group keeps playing"),
            Map.entry("POST " + ROOM + "/unmute", "Unmute the room's own speaker"),
            Map.entry("POST " + ROOM + "/mute/toggle", "Mute the room if it is not muted, else unmute it, judged "
                + "on the speaker when the command runs"),
            Map.entry("PUT " + ROOM + "/volume", "Set the room's volume (0 to 100), clamped to its cap"),
            Map.entry("PUT " + ROOM + "/group-volume", "Set every room of the room's group to one volume, each "
                + "capped at its own maximum; rooms with a fixed output are skipped"),
            Map.entry("POST " + ROOM + "/group", "Join another room's group (the default coordinator's when no "
                + "room is named)"),
            Map.entry("POST " + ROOM + "/ungroup", "Leave the room's group to be on its own"),
            Map.entry("POST " + ROOM + "/group/toggle", "Join the default coordinator's group, or leave it if "
                + "already in it, judged when the command runs"),
            Map.entry("POST " + ROOM + "/favourites/{alias}", "Play a favourite, optionally on a set of rooms at "
                + "a volume set before audio starts"),
            Map.entry("POST " + ROOM + "/stream", "Play a stream URL, optionally on a set of rooms at a volume "
                + "set before audio starts"),
            Map.entry("POST " + ROOM + "/item", "Play a music service's item (a station too), replacing the queue "
                + "or what is loaded, optionally on a set of rooms at a volume set before audio starts"),
            Map.entry("POST " + ROOM + "/ramp", "Ramp the room's volume along a curve, optionally pausing the room "
                + "at the end; any stop, or a change from outside, ends it"),
            Map.entry("DELETE " + ROOM + "/ramp", "Cancel the room's ramp, or the one with the given rampKey"),
            Map.entry("GET " + ROOM, "One room's reported and desired state"),
            Map.entry("GET " + ROOM + "/art", "The artwork of what the room's group is playing, fetched from the "
                + "speaker or an outside host; revalidate with If-None-Match"),
            Map.entry("GET /v1/favourites/{alias}/art", "The artwork of a favourite, fetched from a speaker or an "
                + "outside host; revalidate with If-None-Match"),
            Map.entry("GET /v1/catalogue", "The rooms, favourites and households, with their keys, ids and "
                + "names")),
            SonosApiSchemas.bodies(ROOM), SonosApiSchemas.states());
    }
}
