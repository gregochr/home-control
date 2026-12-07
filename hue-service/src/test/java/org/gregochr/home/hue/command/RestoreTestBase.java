package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.function.Consumer;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.Outcome;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What the snapshot and restore tests share: the saved read of the bridge cut down to its lights (the answer to
 * {@code GET /resource/light}), a way to change a light before it is read, and the PUTs a restore made. The fixture's
 * lights are: light_1 (100) on at 80; light_2 (101) off with a valid mirek; light_3 (102) on at 78 with no colour;
 * light_4 (103) off with a valid mirek and xy; light_5 (104) on with mirek, xy and a gradient; light_6 (105) off with
 * xy and effects. Room 1 holds lights 1 to 4, zone A lights 1 and 5, zone B lights 4 and 6, and zone C lights 5 and 6.
 */
abstract class RestoreTestBase extends ExecutorTestBase {

    protected static final Consumer<ArrayNode> AS_IS = data -> { };
    protected static final int LENGTH = 10_000;

    /** The answer to {@code GET /resource/light}, after the given change to the saved read. */
    static String lightsRead(Consumer<ArrayNode> change) {
        JsonNode root = Fx.changedTree(change);
        ObjectNode answer = BridgeKit.newObject();
        answer.putArray("errors");
        ArrayNode data = answer.putArray("data");
        root.path("data").forEach(resource -> {
            if ("light".equals(resource.path("type").asString())) {
                data.add(resource);
            }
        });
        return answer.toString();
    }

    /** Changes one field of an object that a light has, such as {@code on} or {@code dimming}. */
    static Consumer<ArrayNode> light(int number, String object, String field, Object value) {
        return data -> {
            ObjectNode target = (ObjectNode) Fx.find(data, number).path(object);
            if (value instanceof Boolean flag) {
                target.put(field, flag);
            } else if (value instanceof Double decimal) {
                target.put(field, decimal);
            } else {
                target.put(field, value.toString());
            }
        };
    }

    /** Several changes, one after the other. */
    @SafeVarargs
    static Consumer<ArrayNode> all(Consumer<ArrayNode>... changes) {
        return data -> {
            for (Consumer<ArrayNode> change : changes) {
                change.accept(data);
            }
        };
    }

    /** Takes the group's snapshot from a read of the lights that the given change has altered. */
    protected void snapshotOf(ResourceId group, Consumer<ArrayNode> change) throws Exception {
        rig.kit.fake().enqueueAt(HueRig.LIGHTS, FakeBridge.json(200, lightsRead(change)));
        assertThat(run(group, new SnapshotSpec(), null)).isEqualTo(new Outcome.Succeeded(false, null));
    }

    /** Answers every PUT to any fixture light with success. */
    protected void acceptEveryLight() {
        for (int number = 100; number <= 105; number++) {
            rig.kit.fake().serveAlways(HueRig.lightPath(number), FakeBridge.json(200, HueRig.OK));
        }
    }

    /** The PUTs to lights that the bridge has seen, in order. */
    protected List<FakeBridge.Recorded> lightPuts() {
        return rig.kit.fake().requests().stream().filter(request -> request.method().equals("PUT")
            && request.path().startsWith(HueRig.LIGHT)).toList();
    }

    /** The paths of the light PUTs, in order. */
    protected List<String> lightPutPaths() {
        return lightPuts().stream().map(FakeBridge.Recorded::path).toList();
    }

    /** The {@code dynamics} member that a restore's body ends with. */
    protected static String duration(int milliseconds) {
        return "\"dynamics\":{\"duration\":" + milliseconds + "}";
    }
}
