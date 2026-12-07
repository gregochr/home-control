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
     *   <li>A light that was on gets {@code on:true}, its brightness, exactly one of its colour temperature, its
     *       gradient or its xy colour, its effect ({@code no_effect} unless it was running one) and the duration.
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
            colour(body, light);
            if (light.effect() != null) {
                body.putObject("effects").put("effect", light.effect());
            }
        }
        body.putObject("dynamics").put("duration", durationMs);
        return body;
    }

    /** Colour temperature, a gradient and an xy colour are rival modes: exactly one, in that order, or none. */
    private static void colour(ObjectNode body, LightSnapshot light) {
        if (light.colour() instanceof LightSnapshot.Mirek mirek) {
            body.putObject("color_temperature").put("mirek", mirek.mirek());
        } else if (light.gradientPoints() != null) {
            gradient(body, light);
        } else if (light.colour() instanceof LightSnapshot.Xy xy) {
            xy(body.putObject("color").putObject("xy"), xy);
        }
    }

    private static void xy(ObjectNode target, LightSnapshot.Xy xy) {
        target.put("x", xy.x());
        target.put("y", xy.y());
    }

    private static void gradient(ObjectNode body, LightSnapshot light) {
        ObjectNode gradient = body.putObject("gradient");
        ArrayNode points = gradient.putArray("points");
        light.gradientPoints().forEach(point -> xy(points.addObject().putObject("color").putObject("xy"), point));
        if (light.gradientMode() != null) {
            gradient.put("mode", light.gradientMode());
        }
    }
}
