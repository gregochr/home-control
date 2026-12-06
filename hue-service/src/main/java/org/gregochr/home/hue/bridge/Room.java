package org.gregochr.home.hue.bridge;

import java.util.List;

/**
 * A {@code room}. Its children are devices; the devices' services include the lights.
 *
 * @param id the Hue id
 * @param metadata the name
 * @param children the members
 * @param services the services it offers, among them its grouped light
 */
public record Room(String id, Metadata metadata, List<ResourceRef> children, List<ResourceRef> services) {

    /**
     * Copies the lists.
     *
     * @param id the Hue id
     * @param metadata the name
     * @param children the members
     * @param services the services
     */
    public Room {
        children = Copies.list(children);
        services = Copies.list(services);
    }
}
