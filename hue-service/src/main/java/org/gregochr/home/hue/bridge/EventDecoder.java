package org.gregochr.home.hue.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * Turns one event-stream payload into cache events. A payload is a JSON array of containers, each with a
 * {@code type} of {@code update}, {@code add}, {@code delete} or {@code error} and a {@code data} array of
 * resources. An {@code error} container is logged by count and changes nothing; any other type is ignored.
 * Nothing here logs a payload.
 */
final class EventDecoder {

    private static final Logger LOG = LoggerFactory.getLogger(EventDecoder.class);

    /**
     * Decodes a payload.
     *
     * @param payload the joined {@code data} lines of one event
     * @return the cache events in order, possibly none; empty if the payload was not a JSON array
     */
    Optional<List<CacheEvent>> decode(String payload) {
        JsonNode root;
        try {
            root = BridgeJson.mapper().readTree(payload);
        } catch (JacksonException e) {
            return Optional.empty();
        }
        if (!root.isArray()) {
            return Optional.empty();
        }
        List<CacheEvent> events = new ArrayList<>();
        int errors = 0;
        for (JsonNode container : root) {
            switch (container.path("type").asString("")) {
                case "update" -> add(events, CacheEvent.Kind.UPDATE, container);
                case "add" -> add(events, CacheEvent.Kind.ADD, container);
                case "delete" -> add(events, CacheEvent.Kind.DELETE, container);
                case "error" -> errors++;
                default -> LOG.debug("Ignored an event container of an unknown type");
            }
        }
        if (errors > 0) {
            LOG.warn("The bridge sent {} error event(s) on the event stream", errors);
        }
        return Optional.of(List.copyOf(events));
    }

    private static void add(List<CacheEvent> events, CacheEvent.Kind kind, JsonNode container) {
        for (JsonNode resource : container.path("data")) {
            events.add(new CacheEvent(kind, resource));
        }
    }
}
