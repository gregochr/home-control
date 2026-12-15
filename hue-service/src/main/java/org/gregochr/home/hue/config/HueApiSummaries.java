package org.gregochr.home.hue.config;

import java.util.Map;

import org.gregochr.home.platform.web.openapi.ApiSummaries;

/** The one-line summaries of hue-service's operations, for the OpenAPI document. */
final class HueApiSummaries {

    private static final String KEY = "/v1/{kind}/{key}";

    private HueApiSummaries() {
    }

    static ApiSummaries all() {
        return new ApiSummaries(Map.of(
            "POST " + KEY + "/on", "Turn a room or zone on (kind is rooms or zones); optional transitionMs",
            "POST " + KEY + "/off", "Turn a room or zone off; optional transitionMs",
            "POST " + KEY + "/toggle", "Switch a room or zone to the opposite of its state when the command runs",
            "PUT " + KEY + "/light", "Set on, brightness (percent) and colour temperature (mirek) of a room or zone",
            "POST /v1/scenes/{scene}/recall", "Recall a scene in the group it belongs to",
            "POST /v1/bridge/home/all-off", "Turn every light in the home off, and cancel lighting commands queued "
                + "before it",
            "POST " + KEY + "/snapshot", "Remember every light of a room or zone as it is now (kept in memory)",
            "POST " + KEY + "/snapshot/restore", "Fade a room or zone back to its snapshot, over transitionMs or from "
                + "positionMs to the end of durationMs; fails no-snapshot if there is none",
            "GET /v1/catalogue", "The rooms, zones, scenes and lights, with their keys, ids and names"),
            HueApiSchemas.bodies(), HueApiSchemas.states());
    }
}
