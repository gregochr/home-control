package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.regex.Pattern;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.ramp.Curve;
import tools.jackson.databind.JsonNode;

/**
 * The fields of a ramp request that both services read the same way (STEP-9 2.1): {@code rampKey}, {@code curve},
 * {@code durationMs}, {@code startAt} and {@code thenOff}. Each reader answers a broken rule with a 400
 * {@code invalid-request} whose detail names the field. The numeric ranges of {@code from}, {@code to} and the colour
 * temperature stay with each service.
 *
 * <p>A field that is JSON null counts as absent, nothing is coerced, and an unknown field is ignored.
 */
public final class RampFields {

    /** The least a ramp lasts, in milliseconds. */
    public static final long MIN_DURATION_MS = 1_000;

    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    private RampFields() {
    }

    /**
     * Builds the 400 a broken rule answers with.
     *
     * @param detail which field and what is wrong with it
     * @return the exception to throw
     */
    public static CommandRejectedException invalid(String detail) {
        return new CommandRejectedException(new Problem(ProblemType.INVALID_REQUEST, "Invalid request", detail,
            Map.of()));
    }

    /**
     * Reads the idempotency key.
     *
     * @param body the request's object
     * @return the key, 1 to 64 characters of letters, digits, dot, underscore and hyphen
     * @throws CommandRejectedException {@code invalid-request} if it is missing or breaks the rule
     */
    public static String rampKey(JsonNode body) {
        JsonNode value = field(body, "rampKey");
        if (value == null || !value.isString() || !KEY.matcher(value.stringValue()).matches()) {
            throw invalid("rampKey is required: 1 to 64 characters of letters, digits, '.', '_' and '-'");
        }
        return value.stringValue();
    }

    /**
     * Reads the curve.
     *
     * @param body the request's object
     * @return the curve
     * @throws CommandRejectedException {@code invalid-request} if it is missing or not one of the four
     */
    public static Curve curve(JsonNode body) {
        JsonNode value = field(body, "curve");
        if (value != null && value.isString()) {
            for (Curve curve : Curve.values()) {
                if (curve.wire().equals(value.stringValue())) {
                    return curve;
                }
            }
        }
        throw invalid("curve is required and must be cubic, linear, logarithmic or wake");
    }

    /**
     * Reads the length of the ramp.
     *
     * @param body the request's object
     * @param max the longest a ramp may last
     * @return the length in milliseconds, from {@link #MIN_DURATION_MS} to {@code max}
     * @throws CommandRejectedException {@code invalid-request} if it is missing, not an integer, or out of range
     */
    public static long durationMs(JsonNode body, Duration max) {
        JsonNode value = field(body, "durationMs");
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()
            || value.longValue() < MIN_DURATION_MS || value.longValue() > max.toMillis()) {
            throw invalid("durationMs is required: an integer from " + MIN_DURATION_MS + " to " + max.toMillis());
        }
        return value.longValue();
    }

    /**
     * Reads the optional start instant, which must carry an offset. Whether it is inside the allowed window is
     * {@link RampWindow}'s to say.
     *
     * @param body the request's object
     * @return the instant, or null if absent
     * @throws CommandRejectedException {@code invalid-request} if it is not an RFC 3339 instant with an offset
     */
    public static Instant startAt(JsonNode body) {
        JsonNode value = field(body, "startAt");
        if (value == null) {
            return null;
        }
        if (!value.isString()) {
            throw malformedStartAt();
        }
        try {
            return OffsetDateTime.parse(value.stringValue()).toInstant();
        } catch (DateTimeParseException e) {
            throw malformedStartAt();
        }
    }

    /**
     * Reads {@code thenOff}.
     *
     * @param body the request's object
     * @return the flag, false if absent
     * @throws CommandRejectedException {@code invalid-request} if it is present and not true or false
     */
    public static boolean thenOff(JsonNode body) {
        JsonNode value = field(body, "thenOff");
        if (value == null) {
            return false;
        }
        if (!value.isBoolean()) {
            throw invalid("thenOff must be true or false");
        }
        return value.booleanValue();
    }

    /**
     * Reads one member of the request's object.
     *
     * @param body the request's object, or null
     * @param name the member's name
     * @return the member, or null if the body, the member or its value is absent or JSON null
     */
    public static JsonNode field(JsonNode body, String name) {
        JsonNode value = body == null ? null : body.get(name);
        return value == null || value.isNull() ? null : value;
    }

    private static CommandRejectedException malformedStartAt() {
        return invalid("startAt must be an RFC 3339 instant with an offset, such as 2026-12-14T22:00:00Z");
    }
}
