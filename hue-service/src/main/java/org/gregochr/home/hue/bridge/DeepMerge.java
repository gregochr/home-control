package org.gregochr.home.hue.bridge;

import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Merges an event's partial delta into a resource's JSON tree. Objects merge key by key; arrays and scalars
 * replace. Neither argument is changed, because a published {@link CacheView} may still be reading the old tree.
 */
final class DeepMerge {

    private DeepMerge() {
    }

    static JsonNode merge(JsonNode base, JsonNode delta) {
        if (!base.isObject() || !delta.isObject()) {
            return delta.deepCopy();
        }
        ObjectNode merged = (ObjectNode) base.deepCopy();
        for (Map.Entry<String, JsonNode> entry : delta.properties()) {
            JsonNode existing = merged.get(entry.getKey());
            merged.set(entry.getKey(),
                existing == null ? entry.getValue().deepCopy() : merge(existing, entry.getValue()));
        }
        return merged;
    }
}
