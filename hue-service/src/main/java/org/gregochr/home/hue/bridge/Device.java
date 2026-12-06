package org.gregochr.home.hue.bridge;

import java.util.List;

/**
 * A {@code device}: what carries lights.
 *
 * @param id the Hue id
 * @param metadata the name
 * @param services the services it offers, among them its lights
 */
public record Device(String id, Metadata metadata, List<ResourceRef> services) {

    /**
     * Copies the services.
     *
     * @param id the Hue id
     * @param metadata the name
     * @param services the services
     */
    public Device {
        services = Copies.list(services);
    }
}
