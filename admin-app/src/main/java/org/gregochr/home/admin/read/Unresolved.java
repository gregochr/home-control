package org.gregochr.home.admin.read;

import java.util.Objects;

/**
 * What a catalogue lists as having no usable key, or as matching nothing: a device with a collision or no key, a pin
 * that found no device, or a configured name that found no room.
 *
 * @param kind what it is: {@code rooms}, {@code favourites}, {@code scenes} and so on, or a configuration entry such
 *     as {@code household}; cleaned text
 * @param id the device's hashed id when it is a well-formed one, otherwise empty
 * @param reason why, as the service says it: {@code collision}, {@code no-key}, {@code no-group}, {@code no-room},
 *     {@code pin-unmatched} or something this app does not know; cleaned text
 * @param key the pinned or configured key when it is a valid key, otherwise empty
 */
public record Unresolved(String kind, String id, String reason, String key) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public Unresolved {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(key, "key");
    }
}
