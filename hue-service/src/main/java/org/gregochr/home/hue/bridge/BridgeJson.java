package org.gregochr.home.hue.bridge;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/**
 * The client's own Jackson 3 mapper. It reads CLIP v2's snake_case names and ignores properties it does not know,
 * because the bridge adds fields between firmware versions.
 */
final class BridgeJson {

    private static final ObjectMapper MAPPER = JsonMapper.builder()
        .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .build();

    private BridgeJson() {
    }

    static ObjectMapper mapper() {
        return MAPPER;
    }
}
