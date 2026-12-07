package org.gregochr.home.hue.command;

import org.gregochr.home.hue.catalogue.LightSnapshot;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The {@code PUT light/{id}} body that puts one light back as its snapshot kept it (PLAN 6.6, STEP-3 3c). Nothing
 * read-only is ever sent: a gradient goes back as its points and mode only.
 */
final class RestoreBodies {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private RestoreBodies() {
    }

    /**
     * Builds the body for one light.
     *
     * <ul>
     *   <li>A light with no dimming can't fade, so it gets {@code on} only.
     *   <li>A light that was off fades down: {@code on:false} and the duration.
     *   <li>A light that was on gets {@code on:true}, its brightness, its colour temperature or xy colour, its
     *       gradient, its effect ({@code no_effect} unless it was running one) and the duration.
     * </ul>
     *
     * @param light what the snapshot kept
     * @param durationMs the fade's length for this light, already clamped
     * @return the body
     */
    static JsonNode of(LightSnapshot light, int durationMs) {
        ObjectNode body = MAPPER.createObjectNode();
        body.putObject("on").put("on", light.on());
        if (!light.dimmable()) {
            return body;
        }
        if (light.on()) {
            body.putObject("dimming").put("brightness", light.brightness());
            colour(body, light.colour());
            gradient(body, light);
            if (light.effect() != null) {
                body.putObject("effects").put("effect", light.effect());
            }
        }
        body.putObject("dynamics").put("duration", durationMs);
        return body;
    }

    private static void colour(ObjectNode body, LightSnapshot.Colour colour) {
        switch (colour) {
            case LightSnapshot.Mirek mirek -> body.putObject("color_temperature").put("mirek", mirek.mirek());
            case LightSnapshot.Xy xy -> {
                ObjectNode point = body.putObject("color").putObject("xy");
                point.put("x", xy.x());
                point.put("y", xy.y());
            }
            case null -> {
                // The light had no colour to put back.
            }
        }
    }

    private static void gradient(ObjectNode body, LightSnapshot light) {
        if (light.gradientPoints() == null) {
            return;
        }
        ObjectNode gradient = body.putObject("gradient");
        ArrayNode points = gradient.putArray("points");
        light.gradientPoints().forEach(point -> points.add(point.deepCopy()));
        if (light.gradientMode() != null) {
            gradient.put("mode", light.gradientMode());
        }
    }
}
