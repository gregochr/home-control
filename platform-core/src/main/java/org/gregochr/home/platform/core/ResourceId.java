package org.gregochr.home.platform.core;

import java.util.Objects;

/**
 * The full identity of a resource: the service that owns it, its kind and its key. {@code rooms/lounge} exists in
 * both Sonos and Hue, so anything that merges services uses {@link #identity()} ({@code hue:rooms/lounge}), while
 * a service's own paths and events use {@link #path()}.
 *
 * <p>This type only formats. Nothing in v1 receives an identity string, so there is no parsing.
 *
 * @param service the service that owns the resource, such as {@code hue}
 * @param kind the resource kind, such as {@code rooms}
 * @param key the resource key, such as {@code lounge}
 */
public record ResourceId(ResourceKey service, ResourceKind kind, ResourceKey key) {

    /**
     * Checks that every part is present.
     *
     * @throws NullPointerException if any part is null
     */
    public ResourceId {
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(key, "key");
    }

    /**
     * Returns the path inside the service, as used in {@code /v1/{kind}/{key}}.
     *
     * @return for example {@code rooms/lounge}
     */
    public String path() {
        return kind.value() + "/" + key.value();
    }

    /**
     * Returns the identity that is unique across services.
     *
     * @return for example {@code hue:rooms/lounge}
     */
    public String identity() {
        return service.value() + ":" + path();
    }
}
