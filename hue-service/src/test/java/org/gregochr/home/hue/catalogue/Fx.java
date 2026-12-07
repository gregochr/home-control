package org.gregochr.home.hue.catalogue;

import java.util.function.Consumer;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.bridge.CacheView;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** The saved bridge read, and ways to change it into the cases a test needs. */
public final class Fx {

    public static final ResourceId ROOM_1 = group(HueKinds.ROOMS, "room_1");
    public static final ResourceId ZONE_A = group(HueKinds.ZONES, "zone_a");
    public static final ResourceId ZONE_B = group(HueKinds.ZONES, "zone_b");
    public static final ResourceId ZONE_C = group(HueKinds.ZONES, "zone_c");

    private Fx() {
    }

    /** The fake bridge id with the given number: {@code 00000000-0000-4000-8000-000000000NNN}. */
    public static String id(int number) {
        return String.format("00000000-0000-4000-8000-%012d", number);
    }

    public static ResourceId group(ResourceKind kind, String key) {
        return HueKinds.group(kind, ResourceKey.of(key));
    }

    public static CacheView view() {
        return BridgeKit.fixtureView();
    }

    public static Catalogue catalogue() {
        return CatalogueBuilder.build(view(), Pins.NONE);
    }

    /** The fixture after the given change to its resources' tree. */
    public static CacheView changed(Consumer<ArrayNode> change) {
        return BridgeKit.view(changedTree(change));
    }

    public static JsonNode changedTree(Consumer<ArrayNode> change) {
        JsonNode root = BridgeKit.fixture();
        change.accept((ArrayNode) root.path("data"));
        return root;
    }

    /** The resource with this id, to edit. */
    public static ObjectNode find(ArrayNode data, int number) {
        for (JsonNode resource : data) {
            if (id(number).equals(resource.path("id").asString())) {
                return (ObjectNode) resource;
            }
        }
        throw new IllegalArgumentException("No resource " + number);
    }

    /** Renames the resource. */
    public static Consumer<ArrayNode> rename(int number, String name) {
        return data -> ((ObjectNode) find(data, number).path("metadata")).put("name", name);
    }

    /** Removes the resources with these numbers. */
    public static Consumer<ArrayNode> remove(int... numbers) {
        return data -> {
            for (int index = data.size() - 1; index >= 0; index--) {
                for (int number : numbers) {
                    if (id(number).equals(data.get(index).path("id").asString())) {
                        data.remove(index);
                        break;
                    }
                }
            }
        };
    }
}
