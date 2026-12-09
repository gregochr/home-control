package org.gregochr.home.platform.web.spi;

import java.util.Objects;

import org.gregochr.home.platform.core.ResourceKey;

/**
 * Declares that the application is a device service. Its presence as a bean switches on
 * {@link HomePlatformServiceAutoConfiguration}: the queues, the state store and the {@code /v1} endpoints.
 *
 * @param service the service's name, such as {@code hue}; it is the {@code service} of every event and the first
 *     part of every resource's identity
 */
public record ServiceDescriptor(ResourceKey service) {

    /**
     * Checks the name.
     *
     * @throws NullPointerException if {@code service} is null
     */
    public ServiceDescriptor {
        Objects.requireNonNull(service, "service");
    }
}
