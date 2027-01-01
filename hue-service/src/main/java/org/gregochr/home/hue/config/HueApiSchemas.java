package org.gregochr.home.hue.config;

import static org.gregochr.home.platform.web.openapi.FieldSpec.bool;
import static org.gregochr.home.platform.web.openapi.FieldSpec.dateTime;
import static org.gregochr.home.platform.web.openapi.FieldSpec.integer;
import static org.gregochr.home.platform.web.openapi.FieldSpec.number;
import static org.gregochr.home.platform.web.openapi.FieldSpec.object;
import static org.gregochr.home.platform.web.openapi.FieldSpec.string;
import static org.gregochr.home.platform.web.openapi.FieldSpec.strings;
import static org.gregochr.home.platform.web.openapi.FieldSpec.unknownMembers;

import java.util.List;
import java.util.Map;

import org.gregochr.home.hue.command.BrightnessStepSpec;
import org.gregochr.home.hue.command.Validation;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.web.openapi.BodySpec;
import org.gregochr.home.platform.web.openapi.FieldSpec;
import org.gregochr.home.platform.web.openapi.ObjectSpec;
import org.gregochr.home.platform.web.openapi.ObjectSpec.Alternative;
import org.gregochr.home.platform.web.openapi.StateSpec;

/**
 * The request bodies and the state of hue-service, for the OpenAPI document. They say what {@code docs/API.md} says;
 * the service's own code reads the bodies from JSON by hand, so nothing else checks these against the wire.
 */
final class HueApiSchemas {

    private static final String KEY = "/v1/{kind}/{key}";
    private static final String BRIGHTNESS = "brightness";
    private static final String MIREK = "mirek";
    private static final String TRANSITION = "transitionMs";
    private static final String UNRESOLVED = "unresolved";

    private static final ObjectSpec TRANSITION_REQUEST = ObjectSpec.of("TransitionRequest", transition());
    private static final ObjectSpec BRIGHTNESS_STEP_REQUEST = ObjectSpec.of("BrightnessStepRequest",
        integer("step").nullable().range(1, BrightnessStepSpec.MAX_AMOUNT).describe("The step in percentage points; "
            + "absent for the service's hue.brightness-step (default 5)"),
        integer(TRANSITION).nullable().range(0, Validation.MAX_STEP_TRANSITION_MS)
            .describe("The fade, in milliseconds; at most 800, unlike the other commands; absent for the "
                + "bridge's own"));
    private static final ObjectSpec LIGHT_REQUEST = ObjectSpec.of("LightRequest",
        bool("on").nullable().describe("true to turn on, false to turn off"),
        brightness(), mirek().describe("The colour temperature"), transition())
        .describe("At least one of on, brightness and mirek; on false cannot be combined with brightness or mirek")
        .atLeastOneOf(List.of(Alternative.having("on"), Alternative.having(BRIGHTNESS), Alternative.having(MIREK)))
        .refusing(List.of(Alternative.having(BRIGHTNESS).where("on", false),
            Alternative.having(MIREK).where("on", false)));
    private static final ObjectSpec RECALL_REQUEST = ObjectSpec.of("SceneRecallRequest", transition(),
        brightness().describe("Overrides the scene's brightness: above 0 up to 100, with at most two decimals"),
        string("mode").nullable().oneOf("active", "static", "dynamic").describe("active, the default, lets the "
            + "bridge decide; static stops a dynamic scene animating; dynamic starts its dynamics"));
    private static final ObjectSpec RESTORE_REQUEST = ObjectSpec.of("SnapshotRestoreRequest",
        integer(TRANSITION).nullable().range(0, Integer.MAX_VALUE).describe("The fade lasts this long"),
        integer("positionMs").nullable().range(0, Integer.MAX_VALUE).describe("A playback position, up to "
            + "durationMs"),
        integer("durationMs").nullable().range(0, Integer.MAX_VALUE).describe("The length of what is playing; the "
            + "fade runs to its end"))
        .describe("Exactly one of transitionMs alone, and positionMs with durationMs, which must not be "
            + "more than durationMs")
        .exactlyOneOf(List.of(Alternative.having(TRANSITION).without("positionMs", "durationMs"),
            Alternative.having("positionMs", "durationMs").without(TRANSITION)));

    private static final ObjectSpec RAMP_REQUEST = ObjectSpec.of("RampRequest",
        string("rampKey").required().minLength(1).maxLength(64).describe("The caller's idempotency key, scoped to the "
            + "room or zone: letters, digits, dot, underscore and hyphen. A re-post of the same key and body while the "
            + "ramp is queued or running is answered with the first command; the same key with a different body is a "
            + "new ramp, which replaces the old one"),
        string("curve").required().oneOf(curves())
            .describe("The shape of the ramp"),
        number("from").nullable().range(0, 100).describe("The starting brightness in percent, 0 to 100 with at most "
            + "two decimals; absent for the group's brightness when the ramp starts (0 if it is off)"),
        number("to").required().range(0, 100).describe("The end brightness in percent; 0 ends with the lights off"),
        integer("mirekFrom").nullable().range(Validation.MIN_MIREK, Validation.MAX_MIREK).describe("The starting "
            + "colour temperature; only with mirekTo; absent for the group's reported one"),
        integer("mirekTo").nullable().range(Validation.MIN_MIREK, Validation.MAX_MIREK).describe("The end colour "
            + "temperature"),
        integer("durationMs").required().range(1000, Integer.MAX_VALUE).describe("The length of the ramp, at least "
            + "1000; the service's hue ramp limit (default 4 hours) is the most"),
        dateTime("startAt").nullable().describe("When the ramp starts: at most an hour ahead, and a past start needs "
            + "from (and mirekFrom with mirekTo); absent for now"),
        bool("thenOff").nullable().describe("true to turn the lights off at the end"))
        .describe("A brightness ramp, a colour temperature ramp, or both, along a curve. from equal to to is refused "
            + "unless the colour temperature moves");

    private HueApiSchemas() {
    }

    /**
     * The typed request body of each operation that takes one.
     *
     * @return the bodies, keyed {@code "METHOD /path"}
     */
    static Map<String, BodySpec> bodies() {
        BodySpec transition = BodySpec.optional(TRANSITION_REQUEST);
        BodySpec step = BodySpec.optional(BRIGHTNESS_STEP_REQUEST);
        return Map.of("POST " + KEY + "/brightness/up", step,
            "POST " + KEY + "/brightness/down", step,
            "POST " + KEY + "/on", transition,
            "POST " + KEY + "/off", transition,
            "POST " + KEY + "/toggle", transition,
            "POST /v1/bridge/home/all-off", transition,
            "PUT " + KEY + "/light", BodySpec.required(LIGHT_REQUEST),
            "POST /v1/scenes/{scene}/recall", BodySpec.optional(RECALL_REQUEST),
            "POST " + KEY + "/snapshot/restore", BodySpec.required(RESTORE_REQUEST),
            "POST " + KEY + "/ramp", BodySpec.required(RAMP_REQUEST));
    }

    /**
     * The state of each kind of resource.
     *
     * @return the bridge's status first, then a group's (a room's or a zone's): a state that has gone matches 
     *     the group's schema
     */
    static List<StateSpec> states() {
        return List.of(StateSpec.of(bridgeReported(), bridgeDesired()), StateSpec.of(groupReported(),
            groupDesired()));
    }

    private static String[] curves() {
        return java.util.Arrays.stream(Curve.values()).map(Curve::wire).toArray(String[]::new);
    }

    private static FieldSpec transition() {
        return integer(TRANSITION).nullable().range(0, Validation.MAX_TRANSITION_MS)
            .describe("The fade, in milliseconds");
    }

    private static FieldSpec brightness() {
        return number(BRIGHTNESS).nullable().above(0, 100).describe("Brightness in percent, above 0 up to 100, "
            + "with at most two decimals");
    }

    private static FieldSpec mirek() {
        return integer(MIREK).nullable().range(Validation.MIN_MIREK, Validation.MAX_MIREK);
    }

    private static ObjectSpec groupReported() {
        return ObjectSpec.of("GroupReported",
            string("id").required().describe("The group's hashed id"),
            bool("online").required().describe("Commands to the bridge can work"),
            bool("on").nullable().describe("Any light of the group is on"),
            number(BRIGHTNESS).nullable().describe("Brightness in percent with two decimals; null if the group "
                + "has no dimmable lights"),
            integer(MIREK).nullable().describe("Approximate colour temperature in mirek: the rounded mean of the "
                + "lit lights that show one; null if none does"),
            string("activeScene").nullable().describe("The key of the scene active in the group"),
            dateTime("snapshotAt").nullable().describe("When the group's snapshot was taken; null if it has none"),
            bool("gone").describe("Only when true: the group has been deleted"),
            unknownMembers())
            .describe("A room's or zone's reported state; a group that has gone is exactly id, online false and "
                + "gone true");
    }

    private static ObjectSpec groupDesired() {
        ObjectSpec lighting = ObjectSpec.of("LightingDesired", bool("on"), number(BRIGHTNESS),
            integer(MIREK).describe("The mirek a light command asked for; never compared with the reported one"),
            string("activeScene").nullable());
        return ObjectSpec.of("GroupDesired", object("lighting", lighting))
            .describe("One entry per command family still queued, running or settling");
    }

    private static ObjectSpec bridgeReported() {
        return ObjectSpec.of("BridgeReported",
            string("id").nullable().describe("The bridge's hashed id, or null until the first full read"),
            bool("online").required().describe("Commands can work"),
            bool("tlsFailed").required().describe("The bridge's certificate, pin or identity did not verify"),
            bool("keyRejected").required().describe("The bridge refused the app key"),
            bool("on").nullable().describe("Whether the whole home is on, or null if the bridge reports none"),
            strings(UNRESOLVED).required().describe("What has no usable key, and pins that matched nothing"),
            unknownMembers())
            .describe("The service's status");
    }

    private static ObjectSpec bridgeDesired() {
        ObjectSpec allOff = ObjectSpec.of("AllOffDesired", bool("on"));
        return ObjectSpec.of("BridgeDesired", object("all-off", allOff))
            .describe("One entry per command family still queued, running or settling");
    }
}
