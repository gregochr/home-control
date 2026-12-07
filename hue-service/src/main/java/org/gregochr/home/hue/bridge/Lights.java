package org.gregochr.home.hue.bridge;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/** Reads the lights out of a {@code GET /clip/v2/resource/light} response. */
public final class Lights {

    private static final Logger LOG = LoggerFactory.getLogger(Lights.class);

    private Lights() {
    }

    /**
     * Maps each entry of the response's {@code data} array to a {@link Light}. An entry that does not fit the
     * record is left out and logged, so one odd light cannot hide the rest.
     *
     * @param response the whole response, with its {@code data} array
     * @return the lights, in the order the bridge gave them
     */
    public static List<Light> read(JsonNode response) {
        List<Light> lights = new ArrayList<>();
        for (JsonNode entry : response.path("data")) {
            try {
                lights.add(BridgeJson.mapper().treeToValue(entry, Light.class));
            } catch (JacksonException e) {
                LOG.warn("A light from the bridge does not have the expected shape and was left out");
            }
        }
        return List.copyOf(lights);
    }
}
