package org.gregochr.home.hue.catalogue;

import org.gregochr.home.platform.core.ResourceId;

/**
 * Where the catalogue puts what it learns from the bridge: resources to register, reports to store and occurrences
 * to emit. The platform's queues and state store implement it in {@code config}; tests record the calls.
 */
public interface DeviceSink {

    /**
     * Registers a resource's queue and seeds its state. Called at most once for an identity.
     *
     * @param resource the room, zone or {@code bridge/home}
     */
    void register(ResourceId resource);

    /**
     * Stores a resource's reported state.
     *
     * @param resource a registered resource
     * @param reported its new reported state
     */
    void report(ResourceId resource, Object reported);

    /**
     * Emits an occurrence on a resource.
     *
     * @param resource the resource it happened to
     * @param data the occurrence's payload
     */
    void occurrence(ResourceId resource, Object data);
}
