package org.gregochr.home.hue.bridge;

import java.util.List;

/** The resource types the client keeps. Everything else the bridge has (and it has much) is ignored. */
final class ResourceTypes {

    static final String ROOM = "room";
    static final String ZONE = "zone";
    static final String GROUPED_LIGHT = "grouped_light";
    static final String SCENE = "scene";
    static final String LIGHT = "light";
    static final String DEVICE = "device";
    static final String BRIDGE = "bridge";

    static final List<String> TRACKED = List.of(ROOM, ZONE, GROUPED_LIGHT, SCENE, LIGHT, DEVICE, BRIDGE);

    private ResourceTypes() {
    }
}
