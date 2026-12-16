package org.gregochr.home.hue.command;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The JSON of a ramp's calls to the bridge (STEP-9 2.6): one {@code grouped_light} PUT each, with the colour
 * temperature on the group call (hardware probe 3 showed a group takes it).
 */
final class RampBodies {

    /** The fade of the off call that ends a ramp (liminal's 3 s). */
    static final int OFF_TRANSITION_MS = 3_000;

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private RampBodies() {
    }

    /**
     * A call along the curve, or the call that lands on its target.
     *
     * @param on true if the lights are still to be turned on
     * @param brightness the brightness in percent, or null to leave it
     * @param mirek the colour temperature, or null to leave it
     * @param transitionMs the fade in milliseconds
     * @return the body
     */
    static JsonNode call(boolean on, Double brightness, Integer mirek, long transitionMs) {
        ObjectNode body = MAPPER.createObjectNode();
        if (on) {
            body.putObject("on").put("on", true);
        }
        if (brightness != null) {
            body.putObject("dimming").put("brightness", brightness);
        }
        if (mirek != null) {
            body.putObject("color_temperature").put("mirek", mirek);
        }
        body.putObject("dynamics").put("duration", transitionMs);
        return body;
    }

    /**
     * The call that turns the lights off at the end of a ramp.
     *
     * @return the body
     */
    static JsonNode off() {
        ObjectNode body = MAPPER.createObjectNode();
        body.putObject("on").put("on", false);
        body.putObject("dynamics").put("duration", OFF_TRANSITION_MS);
        return body;
    }
}
