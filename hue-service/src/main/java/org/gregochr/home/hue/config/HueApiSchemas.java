package org.gregochr.home.hue.config;

import static org.gregochr.home.platform.web.openapi.FieldSpec.bool;
import static org.gregochr.home.platform.web.openapi.FieldSpec.dateTime;
import static org.gregochr.home.platform.web.openapi.FieldSpec.integer;
import static org.gregochr.home.platform.web.openapi.FieldSpec.number;
import static org.gregochr.home.platform.web.openapi.FieldSpec.object;
import static org.gregochr.home.platform.web.openapi.FieldSpec.string;
import static org.gregochr.home.platform.web.openapi.FieldSpec.strings;

import java.util.List;
import java.util.Map;

import org.gregochr.home.hue.command.Validation;
import org.gregochr.home.platform.web.openapi.BodySpec;
import org.gregochr.home.platform.web.openapi.FieldSpec;
import org.gregochr.home.platform.web.openapi.ObjectSpec;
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
    private static final ObjectSpec LIGHT_REQUEST = ObjectSpec.of("LightRequest",
        bool("on").describe("true to turn on, false to turn off; false cannot be combined with brightness or mirek"),
        brightness(), mirek().describe("The colour temperature"), transition())
        .describe("At least one of on, brightness and mirek")
        .atLeastOneOf(List.of(List.of("on"), List.of(BRIGHTNESS), List.of(MIREK)));
    private static final ObjectSpec RECALL_REQUEST = ObjectSpec.of("SceneRecallRequest", transition(),
        brightness().describe("Overrides the scene's brightness"),
        string("mode").oneOf("active", "static", "dynamic").describe("active, the default, lets the bridge decide; "
            + "static stops a dynamic scene animating; dynamic starts its dynamics"));
    private static final ObjectSpec RESTORE_REQUEST = ObjectSpec.of("SnapshotRestoreRequest",
        integer(TRANSITION).range(0, Integer.MAX_VALUE).describe("The fade lasts this long"),
        integer("positionMs").range(0, Integer.MAX_VALUE).describe("A playback position, up to durationMs"),
        integer("durationMs").range(0, Integer.MAX_VALUE).describe("The length of what is playing; the fade runs "
            + "to its end"))
        .describe("Exactly one of transitionMs, and positionMs with durationMs")
        .exactlyOneOf(List.of(List.of(TRANSITION), List.of("positionMs", "durationMs")));

    private HueApiSchemas() {
    }

    /**
     * The typed request body of each operation that takes one.
     *
     * @return the bodies, keyed {@code "METHOD /path"}
     */
    static Map<String, BodySpec> bodies() {
        BodySpec transition = BodySpec.optional(TRANSITION_REQUEST);
        return Map.of("POST " + KEY + "/on", transition,
            "POST " + KEY + "/off", transition,
            "POST " + KEY + "/toggle", transition,
            "POST /v1/bridge/home/all-off", transition,
            "PUT " + KEY + "/light", BodySpec.required(LIGHT_REQUEST),
            "POST /v1/scenes/{scene}/recall", BodySpec.optional(RECALL_REQUEST),
            "POST " + KEY + "/snapshot/restore", BodySpec.required(RESTORE_REQUEST));
    }

    /**
     * The state of each kind of resource.
     *
     * @return a group's (a room's or a zone's), and the bridge's
     */
    static List<StateSpec> states() {
        return List.of(StateSpec.of(groupReported(), groupDesired()), StateSpec.of(bridgeReported(),
            bridgeDesired()));
    }

    private static FieldSpec transition() {
        return integer(TRANSITION).range(0, Validation.MAX_TRANSITION_MS).describe("The fade, in milliseconds");
    }

    private static FieldSpec brightness() {
        return number(BRIGHTNESS).above(0, 100).describe("Brightness in percent, above 0 up to 100, with at most "
            + "two decimals");
    }

    private static FieldSpec mirek() {
        return integer(MIREK).range(Validation.MIN_MIREK, Validation.MAX_MIREK);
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
            bool("gone").describe("Only when true: the group has been deleted"))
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
            bool("on").nullable().describe("Whether the whole home is on, or null if unknown"),
            strings(UNRESOLVED).required().describe("What has no usable key, and pins that matched nothing"))
            .describe("The service's status");
    }

    private static ObjectSpec bridgeDesired() {
        ObjectSpec allOff = ObjectSpec.of("AllOffDesired", bool("on"));
        return ObjectSpec.of("BridgeDesired", object("all-off", allOff))
            .describe("One entry per command family still queued, running or settling");
    }
}
