package org.gregochr.home.hue.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.jayway.jsonpath.JsonPath;

import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.state.ResourceState;

import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** The changes to the fixture bridge that the Hue pact's provider states are made of. */
final class HuePactFixtures {

    private HuePactFixtures() {
    }

    /** The fixture with the names the pact uses: room lounge, zone guest_room and its scene guest_room_relax. */
    static Consumer<ArrayNode> named() {
        return Fx.rename(10, "Lounge").andThen(Fx.rename(11, "Guest Room")).andThen(Fx.rename(308, "Relax"));
    }

    /** The named fixture with a scene the zone is showing. */
    static Consumer<ArrayNode> sceneActive(int number) {
        return data -> ((ObjectNode) Fx.find(data, number).path("status")).put("active", "static");
    }

    /** A manual change names no active scene, which Pact cannot say: the service's own bytes must not have one. */
    static void assertDesiredBrightnessWithoutScene(String json) {
        Map<String, Object> lighting = JsonPath.read(json, "$.data.desired.lighting");
        assertThat(lighting).containsKey("brightness").doesNotContainKey("activeScene");
    }

    /** A state that says the resource has gone. */
    static Predicate<ResourceState> gone() {
        return state -> state.reported() instanceof GoneState gone && gone.gone();
    }

    /** A state that says the resource is offline. */
    static Predicate<ResourceState> offline() {
        return state -> state.reported() instanceof ReportsOnline home && !home.online();
    }

    /** The named fixture with room lounge lit and zone guest_room showing its scene guest_room_relax. */
    static Consumer<ArrayNode> lit() {
        return named().andThen(sceneActive(308)).andThen(lounge(true, 40.0));
    }

    /** The named room lounge's light, on or off, at a brightness. */
    static Consumer<ArrayNode> lounge(boolean on, double brightness) {
        return data -> {
            ObjectNode light = Fx.find(data, 20);
            ((ObjectNode) light.path("on")).put("on", on);
            ((ObjectNode) light.path("dimming")).put("brightness", brightness);
        };
    }
}
