package org.gregochr.home.sonos.command;

import java.time.Instant;

import org.gregochr.home.platform.core.command.RampFields;
import org.gregochr.home.platform.core.command.RampWindow;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.sonos.room.SonosProblems;
import org.gregochr.home.sonos.room.SonosSettings;
import tools.jackson.databind.JsonNode;

/**
 * The rules for a ramp request's body (docs/STEP-9.md 2.1). Anything that breaks one is a 400 at enqueue. Fields this
 * service does not use (a Hue ramp's colour temperatures) are ignored, so one client body can go to either service.
 */
public final class RampValidation {

    private static final String TO = "to";

    private RampValidation() {
    }

    /**
     * Checks a ramp body.
     *
     * @param body the parsed body, or null if there was none
     * @param window where a {@code startAt} may fall, and the longest ramp
     * @return the request
     */
    public static RampRequest ramp(JsonNode body, RampWindow window) {
        if (body == null || !body.isObject()) {
            throw SonosProblems.invalid("The body must be a JSON object such as {\"rampKey\": \"sleep-1\","
                + " \"curve\": \"cubic\", \"to\": 0, \"durationMs\": 60000}");
        }
        String key = RampFields.rampKey(body);
        Curve curve = RampFields.curve(body);
        Integer from = level(body, "from", false);
        int to = level(body, TO, true);
        long durationMs = RampFields.durationMs(body, window.maxDuration());
        Instant startAt = window.startAt(body);
        boolean thenOff = RampFields.thenOff(body);
        if (from != null && from == to) {
            throw SonosProblems.invalid("from and to must differ");
        }
        if (startAt != null && window.past(startAt) && from == null) {
            throw SonosProblems.invalid("A startAt in the past needs from, so the ramp can be resumed part-way");
        }
        return new RampRequest(key, curve, from, to, durationMs, startAt, thenOff, window.now());
    }

    private static Integer level(JsonNode body, String name, boolean required) {
        JsonNode value = body.get(name);
        if (value == null || value.isNull()) {
            if (required) {
                throw SonosProblems.invalid(name + " must be an integer from 0 to " + SonosSettings.VOLUME_MAX);
            }
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0
            || value.intValue() > SonosSettings.VOLUME_MAX) {
            throw SonosProblems.invalid(name + " must be an integer from 0 to " + SonosSettings.VOLUME_MAX);
        }
        return value.intValue();
    }
}
