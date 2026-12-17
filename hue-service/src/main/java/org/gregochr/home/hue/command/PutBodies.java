package org.gregochr.home.hue.command;

import org.gregochr.home.hue.catalogue.Lighting;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The JSON each command sends to the bridge (PLAN 6.1). One command is exactly one call, and what it sends is what
 * the table in STEP-3 says: a {@code light} sets {@code on:true} when it sets brightness or mirek; a recall sends
 * {@code dimming} only when it was given a brightness, and a duration only when it was given a transition.
 */
final class PutBodies {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private PutBodies() {
    }

    /** The body for a grouped light: on, off and toggle (whose direction the platform froze into {@code target}). */
    static JsonNode groupedLight(HueSpec spec, Object target) {
        return switch (spec) {
            case OnSpec on -> onOff(true, on.transitionMs());
            case OffSpec off -> onOff(false, off.transitionMs());
            case AllOffSpec allOff -> onOff(false, allOff.transitionMs());
            case ToggleSpec toggle -> onOff(Boolean.TRUE.equals(Lighting.from(target).on()), toggle.transitionMs());
            case LightSpec light -> light(light);
            case RecallSpec _, SnapshotSpec _, RestoreSpec _, RampSpec _ -> throw new IllegalArgumentException(
                spec.name() + " is not a grouped light call");
        };
    }

    static JsonNode recall(RecallSpec spec) {
        ObjectNode body = MAPPER.createObjectNode();
        ObjectNode recall = body.putObject("recall");
        recall.put("action", spec.mode().action());
        if (spec.transitionMs() != null) {
            recall.put("duration", spec.transitionMs());
        }
        if (spec.brightness() != null) {
            recall.putObject("dimming").put("brightness", spec.brightness());
        }
        return body;
    }

    private static JsonNode onOff(boolean on, Integer transitionMs) {
        ObjectNode body = MAPPER.createObjectNode();
        body.putObject("on").put("on", on);
        duration(body, transitionMs);
        return body;
    }

    private static JsonNode light(LightSpec spec) {
        ObjectNode body = MAPPER.createObjectNode();
        boolean on = spec.on() != null || spec.brightness() != null || spec.mirek() != null;
        if (on) {
            body.putObject("on").put("on", true);
        }
        if (spec.brightness() != null) {
            body.putObject("dimming").put("brightness", spec.brightness());
        }
        if (spec.mirek() != null) {
            body.putObject("color_temperature").put("mirek", spec.mirek());
        }
        duration(body, spec.transitionMs());
        return body;
    }

    private static void duration(ObjectNode body, Integer transitionMs) {
        if (transitionMs != null) {
            body.putObject("dynamics").put("duration", transitionMs);
        }
    }
}
