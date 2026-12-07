package org.gregochr.home.sonos.room;

import org.gregochr.home.platform.core.ResourceId;

/** Where the room assembler sends what it works out: the platform's queues and event store, behind one seam. */
public interface DeviceSink {

    /**
     * Registers a resource, once, before anything is reported for it.
     *
     * @param resource the resource
     */
    void register(ResourceId resource);

    /**
     * Reports a resource's new state.
     *
     * @param resource the resource
     * @param reported its state
     */
    void report(ResourceId resource, Object reported);

    /**
     * Publishes an occurrence, such as {@code catalogue-changed}.
     *
     * @param resource the resource it concerns
     * @param data the event's data
     */
    void occurrence(ResourceId resource, Object data);
}
