package org.gregochr.home.hue.catalogue;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;

/** The names hue-service gives to its service, its resource kinds and its one fixed resource. */
public final class HueKinds {

    /** The service's name, the first part of every identity. */
    public static final ResourceKey SERVICE = ResourceKey.of("hue");
    /** Rooms: resources with state and a queue. */
    public static final ResourceKind ROOMS = ResourceKind.of("rooms");
    /** Zones: resources with state and a queue. */
    public static final ResourceKind ZONES = ResourceKind.of("zones");
    /** Scenes: catalogue entries only, addressed as {@code /v1/scenes/{key}/recall}. */
    public static final ResourceKind SCENES = ResourceKind.of("scenes");
    /** Lights: catalogue entries only in v1. */
    public static final ResourceKind LIGHTS = ResourceKind.of("lights");
    /** The kind of the one bridge resource. */
    public static final ResourceKind BRIDGE = ResourceKind.of("bridge");
    /** {@code bridge/home}: the bridge's status and the target of all-off. */
    public static final ResourceId HOME = new ResourceId(SERVICE, BRIDGE, ResourceKey.of("home"));

    private HueKinds() {
    }

    /**
     * Returns the identity of a room or zone.
     *
     * @param kind {@link #ROOMS} or {@link #ZONES}
     * @param key the group's key
     * @return the resource
     */
    public static ResourceId group(ResourceKind kind, ResourceKey key) {
        return new ResourceId(SERVICE, kind, key);
    }
}
