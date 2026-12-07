package org.gregochr.home.platform.core.naming;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceKey;

/**
 * The rules every service's pins share. Each failure stops startup with a message that names the property: a pinned
 * key that is not a valid {@link ResourceKey}, an id that is not 16 hex characters ({@link DeviceIds}), two pins with
 * the same key in one kind, and two pins with the same id in one kind. A pin whose id matches nothing is not an
 * error here, since the device may be offline: the catalogue lists it as unresolved.
 */
public final class PinChecks {

    private PinChecks() {
    }

    /**
     * Checks one kind's pins.
     *
     * @param kind the property the pins are set under, such as {@code "hue.pins.rooms"}, for the messages
     * @param pins the pins in the order they were written, which may repeat a key
     * @return key to id, with every id in lower case
     * @throws IllegalArgumentException if a rule is broken
     */
    public static Map<String, String> check(String kind, Collection<? extends Map.Entry<String, String>> pins) {
        Map<String, String> checked = new LinkedHashMap<>();
        Set<String> ids = new HashSet<>();
        for (Map.Entry<String, String> pin : pins) {
            String key = pin.getKey();
            if (!ResourceKey.isValid(key)) {
                throw new IllegalArgumentException(kind + " has the key '" + key + "', which is not "
                    + "valid: use a lowercase letter, then up to 31 lowercase letters, digits or underscores");
            }
            String id = pin.getValue() == null ? "" : pin.getValue().toLowerCase(Locale.ROOT);
            if (!DeviceIds.isValid(id)) {
                throw new IllegalArgumentException(kind + "." + key
                    + " must be the 16 hex characters of an id from GET /v1/catalogue");
            }
            if (checked.containsKey(key)) {
                throw new IllegalArgumentException(kind + " pins the key '" + key + "' twice");
            }
            if (!ids.add(id)) {
                throw new IllegalArgumentException(kind + "." + key + " repeats an id that another "
                    + "pin of the same kind already uses");
            }
            checked.put(key, id);
        }
        return checked;
    }
}
