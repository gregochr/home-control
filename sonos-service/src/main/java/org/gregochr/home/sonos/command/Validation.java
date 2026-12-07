package org.gregochr.home.sonos.command;

import org.gregochr.home.sonos.room.SonosProblems;
import org.gregochr.home.sonos.room.SonosSettings;
import tools.jackson.databind.JsonNode;

/** The rules for request bodies. Anything that breaks one is a 400 at enqueue. */
public final class Validation {

    private static final String VALUE = "value";

    private Validation() {
    }

    /**
     * Reads the volume of {@code {"value": n}}, where {@code n} is a JSON integer from 0 to 100. A string, a
     * fraction, a missing value and any other body shape are refused; unknown fields are ignored.
     *
     * @param body the parsed body, or null if there was none
     * @return the volume
     */
    public static int volume(JsonNode body) {
        if (body == null || body.isNull() || body.isMissingNode() || !body.isObject()) {
            throw SonosProblems.invalid("The body must be a JSON object such as {\"value\": 30}");
        }
        JsonNode value = body.get(VALUE);
        if (value == null || value.isNull() || !value.isIntegralNumber() || !value.canConvertToInt()
            || value.intValue() < 0 || value.intValue() > SonosSettings.VOLUME_MAX) {
            throw SonosProblems.invalid("value must be an integer from 0 to " + SonosSettings.VOLUME_MAX);
        }
        return value.intValue();
    }
}
