package org.gregochr.home.hue.bridge;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import tools.jackson.databind.JsonNode;

/**
 * The client's copy of the bridge's rooms, zones, scenes and lights. Each resource is kept as a JSON tree, so an
 * event's partial delta can be deep-merged into it and the result mapped to the record again. Every batch (a full
 * read, a batch of events) makes a new immutable {@link CacheView}, published through a volatile field, so
 * readers never lock. Writers take turns.
 */
public final class BridgeCache {

    private final String expectedBridgeId;
    private final CacheViews views = new CacheViews(BridgeJson.mapper());
    private final Object writers = new Object();
    private volatile State state = new State(emptyTrees(), CacheView.empty());

    /** The trees the current view was built from. */
    private record State(Map<String, Map<String, JsonNode>> trees, CacheView view) {
    }

    /**
     * Creates an empty cache.
     *
     * @param expectedBridgeId {@code hue.bridge-id}; every full read must come from this bridge
     */
    public BridgeCache(String expectedBridgeId) {
        this.expectedBridgeId = Objects.requireNonNull(expectedBridgeId, "expectedBridgeId");
    }

    /**
     * Returns the current view.
     *
     * @return the view; empty before the first full read
     */
    public CacheView current() {
        return state.view();
    }

    /**
     * Replaces the cache with a full read ({@code GET /clip/v2/resource}). The read's {@code bridge} resource
     * must carry the configured bridge ID, ignoring case; if it doesn't, nothing is replaced.
     *
     * @param response the whole response, with its {@code data} array
     * @return whether the cache was replaced
     */
    public CacheUpdate replace(JsonNode response) {
        Map<String, Map<String, JsonNode>> trees = emptyTrees();
        for (JsonNode resource : response.path("data")) {
            String type = resource.path("type").asString("");
            String id = resource.path("id").asString("");
            if (trees.containsKey(type) && !id.isEmpty()) {
                trees.get(type).put(id, resource);
            }
        }
        CacheView view = views.build(trees);
        boolean sameBridge = view.bridge().map(BridgeResource::bridgeId)
            .filter(expectedBridgeId::equalsIgnoreCase).isPresent();
        if (!sameBridge) {
            return CacheUpdate.IDENTITY_MISMATCH;
        }
        synchronized (writers) {
            state = new State(trees, view);
        }
        return CacheUpdate.REPLACED;
    }

    /**
     * Applies a batch of events and publishes one new view for the whole batch. An update to a resource the cache
     * has never seen, and any event about a type the client does not keep, is ignored.
     *
     * @param events the events, in arrival order
     * @return the new view
     */
    public CacheView apply(List<CacheEvent> events) {
        synchronized (writers) {
            Map<String, Map<String, JsonNode>> trees = copyOf(state.trees());
            events.forEach(event -> applyOne(trees, event));
            state = new State(trees, views.build(trees));
            return state.view();
        }
    }

    private static void applyOne(Map<String, Map<String, JsonNode>> trees, CacheEvent event) {
        Map<String, JsonNode> ofType = trees.get(event.data().path("type").asString(""));
        String id = event.data().path("id").asString("");
        if (ofType == null || id.isEmpty()) {
            return;
        }
        switch (event.kind()) {
            case ADD -> ofType.put(id, event.data());
            case UPDATE -> ofType.computeIfPresent(id, (key, existing) -> DeepMerge.merge(existing, event.data()));
            case DELETE -> ofType.remove(id);
        }
    }

    private static Map<String, Map<String, JsonNode>> emptyTrees() {
        Map<String, Map<String, JsonNode>> trees = new LinkedHashMap<>();
        ResourceTypes.TRACKED.forEach(type -> trees.put(type, new LinkedHashMap<>()));
        return trees;
    }

    private static Map<String, Map<String, JsonNode>> copyOf(Map<String, Map<String, JsonNode>> trees) {
        Map<String, Map<String, JsonNode>> copy = new LinkedHashMap<>();
        trees.forEach((type, resources) -> copy.put(type, new LinkedHashMap<>(resources)));
        return copy;
    }
}
