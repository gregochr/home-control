package org.gregochr.home.hue.command;

import java.math.BigDecimal;
import java.util.Optional;

import org.gregochr.home.hue.catalogue.HueProblems;

import tools.jackson.databind.JsonNode;

/**
 * Checks request bodies (PLAN 6.1, STEP-3 "Validation"). Every rule that is broken is a 400 {@code invalid-request}
 * with a detail that names the field. Unknown fields are ignored, a missing body counts as {@code {}}, and a field
 * that is JSON null counts as absent. Nothing is coerced: {@code "50"} is not a number, and {@code 33.333} is
 * rejected, never rounded.
 */
public final class Validation {

    /** The largest {@code transitionMs}. Provisional: step 3d measures the bridge's own maximum and sets it. */
    public static final int MAX_TRANSITION_MS = 6_553_500;
    /** The lowest {@code mirek} the bridge takes. */
    public static final int MIN_MIREK = 153;
    /** The highest {@code mirek} the bridge takes. */
    public static final int MAX_MIREK = 500;

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final int BRIGHTNESS_SCALE = 2;
    private static final String BRIGHTNESS = "brightness";
    private static final String MIREK = "mirek";
    private static final String TRANSITION = "transitionMs";

    /**
     * A checked {@code PUT …/light} body.
     *
     * @param on true, or null if absent ({@code on:false} is an off command and never gets here)
     * @param brightness the brightness in percent, or null
     * @param mirek the colour temperature, or null
     * @param transitionMs the fade, or null
     */
    public record LightRequest(Boolean on, Double brightness, Integer mirek, Integer transitionMs) {
    }

    /**
     * A checked {@code POST …/recall} body.
     *
     * @param brightness the brightness in percent, or null
     * @param mode how to recall the scene; {@code active} if absent
     * @param transitionMs the fade, or null
     */
    public record RecallRequest(Double brightness, RecallMode mode, Integer transitionMs) {
    }

    private Validation() {
    }

    /**
     * Checks the body of {@code on}, {@code off}, {@code toggle} and {@code all-off}, which take only a transition.
     *
     * @param body the body, or null if the request had none
     * @return {@code transitionMs}, or null if absent
     */
    public static Integer transition(JsonNode body) {
        JsonNode object = object(body);
        return integer(object, "transitionMs", 0, MAX_TRANSITION_MS);
    }

    /**
     * Checks a {@code light} body.
     *
     * @param body the body, or null
     * @return the request; {@code on:false} is returned as {@code on = false} with nothing else set
     */
    public static LightRequest light(JsonNode body) {
        JsonNode object = object(body);
        Boolean on = bool(object, "on");
        Double brightness = brightness(object);
        Integer mirek = integer(object, MIREK, MIN_MIREK, MAX_MIREK);
        Integer transition = integer(object, "transitionMs", 0, MAX_TRANSITION_MS);
        if (on == null && brightness == null && mirek == null) {
            throw HueProblems.invalid("Give at least one of on, brightness and mirek");
        }
        if (Boolean.FALSE.equals(on) && (brightness != null || mirek != null)) {
            throw HueProblems.invalid("brightness and mirek cannot be set with on:false");
        }
        return new LightRequest(on, brightness, mirek, transition);
    }

    /**
     * Checks a scene recall body.
     *
     * @param body the body, or null
     * @return the request
     */
    public static RecallRequest recall(JsonNode body) {
        JsonNode object = object(body);
        return new RecallRequest(brightness(object), mode(object), integer(object, "transitionMs", 0,
            MAX_TRANSITION_MS));
    }

    /**
     * Checks a snapshot restore body: exactly one of {@code {transitionMs}} and {@code {positionMs, durationMs}}.
     * A length over {@link #MAX_TRANSITION_MS} is accepted; the restore caps it per light.
     *
     * @param body the body, or null
     * @return the length of the fade in milliseconds, which is {@code durationMs - positionMs} in the second form
     */
    public static int restore(JsonNode body) {
        JsonNode object = object(body);
        Integer transition = integer(object, TRANSITION, 0, Integer.MAX_VALUE);
        Integer position = integer(object, "positionMs", 0, Integer.MAX_VALUE);
        Integer duration = integer(object, "durationMs", 0, Integer.MAX_VALUE);
        if (transition != null && (position != null || duration != null)) {
            throw HueProblems.invalid("Give either transitionMs or positionMs with durationMs, not both");
        }
        if (transition != null) {
            return transition;
        }
        if (position == null || duration == null) {
            throw HueProblems.invalid("Give transitionMs, or both positionMs and durationMs");
        }
        if (position > duration) {
            throw HueProblems.invalid("positionMs must not be more than durationMs");
        }
        return duration - position;
    }

    private static JsonNode object(JsonNode body) {
        if (body == null || body.isNull() || body.isMissingNode()) {
            return null;
        }
        if (!body.isObject()) {
            throw HueProblems.invalid("The body must be a JSON object");
        }
        return body;
    }

    private static JsonNode field(JsonNode object, String name) {
        JsonNode value = object == null ? null : object.get(name);
        return value == null || value.isNull() ? null : value;
    }

    private static Boolean bool(JsonNode object, String name) {
        JsonNode value = field(object, name);
        if (value == null) {
            return null;
        }
        if (!value.isBoolean()) {
            throw HueProblems.invalid(name + " must be true or false");
        }
        return value.booleanValue();
    }

    private static Integer integer(JsonNode object, String name, int min, int max) {
        JsonNode value = field(object, name);
        if (value == null) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < min
            || value.intValue() > max) {
            throw HueProblems.invalid(name + " must be an integer from " + min + " to " + max);
        }
        return value.intValue();
    }

    private static Double brightness(JsonNode object) {
        JsonNode value = field(object, BRIGHTNESS);
        if (value == null) {
            return null;
        }
        if (!value.isNumber()) {
            throw HueProblems.invalid("brightness must be a number");
        }
        if (value.isFloatingPointNumber() && !Double.isFinite(value.doubleValue())) {
            throw HueProblems.invalid("brightness must be a finite number");
        }
        BigDecimal percent = value.decimalValue();
        if (percent.signum() <= 0 || percent.compareTo(HUNDRED) > 0) {
            throw HueProblems.invalid("brightness must be more than 0 and at most 100");
        }
        if (percent.stripTrailingZeros().scale() > BRIGHTNESS_SCALE) {
            throw HueProblems.invalid("brightness must have at most two decimal places");
        }
        return percent.doubleValue();
    }

    private static RecallMode mode(JsonNode object) {
        JsonNode value = field(object, "mode");
        if (value == null) {
            return RecallMode.ACTIVE;
        }
        Optional<RecallMode> mode = value.isString() ? RecallMode.parse(value.stringValue()) : Optional.empty();
        return mode.orElseThrow(() -> HueProblems.invalid("mode must be active, static or dynamic"));
    }
}
