package org.gregochr.home.hue.catalogue;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceKey;

/**
 * The rules for {@code hue.pins} (STEP-3, "Keys and pins"). Each of these fails startup, with a message that names
 * the property: a pinned key that is not a valid {@link ResourceKey}, an id that is not 16 hex characters, two pins
 * with the same key in one kind, and two pins with the same id in one kind. A pin whose id matches nothing is not
 * an error here, since the bridge may be offline: the catalogue lists it as unresolved.
 */
public final class PinRules {

    private PinRules() {
    }

    /**
     * Checks all four kinds.
     *
     * @param rooms room key to id, or null for none
     * @param zones zone key to id, or null for none
     * @param scenes scene key to id, or null for none
     * @param lights light key to id, or null for none
     * @return the pins, with every id in lower case
     * @throws IllegalArgumentException if a rule is broken
     */
    public static Pins parse(Map<String, String> rooms, Map<String, String> zones, Map<String, String> scenes,
            Map<String, String> lights) {
        return new Pins(check("rooms", entries(rooms)), check("zones", entries(zones)),
            check("scenes", entries(scenes)), check("lights", entries(lights)));
    }

    /**
     * Checks one kind's pins.
     *
     * @param kind the kind's name, for the messages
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
                throw new IllegalArgumentException("hue.pins." + kind + " has the key '" + key + "', which is not "
                    + "valid: use a lowercase letter, then up to 31 lowercase letters, digits or underscores");
            }
            String id = pin.getValue() == null ? "" : pin.getValue().toLowerCase(Locale.ROOT);
            if (!HueIds.isValid(id)) {
                throw new IllegalArgumentException("hue.pins." + kind + "." + key
                    + " must be the 16 hex characters of an id from GET /v1/catalogue");
            }
            if (checked.containsKey(key)) {
                throw new IllegalArgumentException("hue.pins." + kind + " pins the key '" + key + "' twice");
            }
            if (!ids.add(id)) {
                throw new IllegalArgumentException("hue.pins." + kind + "." + key + " repeats an id that another "
                    + "pin of the same kind already uses");
            }
            checked.put(key, id);
        }
        return checked;
    }

    private static Collection<Map.Entry<String, String>> entries(Map<String, String> pins) {
        return pins == null ? List.of() : List.copyOf(pins.entrySet());
    }
}
