package org.gregochr.home.hue.config;

import java.util.Map;

import org.gregochr.home.platform.web.openapi.ApiSummaries;

/** The one-line summaries of hue-service's operations, for the OpenAPI document. */
final class HueApiSummaries {

    private static final String KEY = "/v1/{kind}/{key}";

    private HueApiSummaries() {
    }

    static ApiSummaries all() {
        return new ApiSummaries(Map.ofEntries(
            Map.entry("POST " + KEY + "/on", "Turn a room or zone on (kind is rooms or zones); optional transitionMs"),
            Map.entry("POST " + KEY + "/off", "Turn a room or zone off; optional transitionMs"),
            Map.entry("POST " + KEY + "/toggle",
                "Switch a room or zone to the opposite of its state when the command runs"),
            Map.entry("POST " + KEY + "/brightness/up", "Raise the brightness of a room or zone by a step; "
                + "from off, turn it on at the step"),
            Map.entry("POST " + KEY + "/brightness/down", "Lower the brightness of a room or zone by a step; it "
                + "never turns the lights off, and does nothing when they are"),
            Map.entry("PUT " + KEY + "/light",
                "Set on, brightness (percent) and colour temperature (mirek) of a room or zone"),
            Map.entry("POST /v1/scenes/{scene}/recall", "Recall a scene in the group it belongs to"),
            Map.entry("POST /v1/bridge/home/all-off",
                "Turn every light in the home off, and cancel lighting commands and ramps queued before it"),
            Map.entry("POST " + KEY + "/snapshot", "Remember every light of a room or zone as it is now (kept in "
                + "memory)"),
            Map.entry("POST " + KEY + "/snapshot/restore", "Fade a room or zone back to its snapshot, over "
                + "transitionMs or from positionMs to the end of durationMs; fails no-snapshot if there is none"),
            Map.entry("POST " + KEY + "/ramp", "Move a room's or zone's brightness, colour temperature or both along "
                + "a curve over durationMs; one ramp per group, a newer one replaces it"),
            Map.entry("DELETE " + KEY + "/ramp", "Cancel the ramp on a room or zone (optionally only the one with "
                + "rampKey), leaving the lights where they are; works while the bridge is offline"),
            Map.entry("GET /v1/catalogue", "The rooms, zones, scenes and lights, with their keys, ids and names")),
            HueApiSchemas.bodies(), HueApiSchemas.states());
    }
}
