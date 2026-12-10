package org.gregochr.home.thermostat.zone;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;

/** The names thermostat-service gives to its service and its two resource kinds. */
public final class ThermostatKinds {

    /** The service's name, the first part of every identity. */
    public static final ResourceKey SERVICE = ResourceKey.of("thermostat");
    /** Zones: resources with state and a queue. */
    public static final ResourceKind ZONES = ResourceKind.of("zones");
    /** Schedules: resources with state, never commanded. */
    public static final ResourceKind SCHEDULES = ResourceKind.of("schedules");

    private ThermostatKinds() {
    }

    /**
     * Returns the identity of a zone.
     *
     * @param key the zone's key
     * @return the resource
     */
    public static ResourceId zone(ResourceKey key) {
        return new ResourceId(SERVICE, ZONES, key);
    }

    /**
     * Returns the identity of a zone's schedule.
     *
     * @param key the zone's key
     * @return the resource
     */
    public static ResourceId schedule(ResourceKey key) {
        return new ResourceId(SERVICE, SCHEDULES, key);
    }
}
