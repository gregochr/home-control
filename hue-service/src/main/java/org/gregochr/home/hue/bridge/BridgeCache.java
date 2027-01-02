package org.gregochr.home.hue.bridge;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;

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
    private volatile State state = new State(emptyTrees(), CacheView.empty(), 0);

    /** The trees the current view was built from, and how many batches have been published. */
    private record State(Map<String, Map<String, JsonNode>> trees, CacheView view, long version) {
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
     * <p>The replacement discards whatever {@link #apply} did since the read began, so no {@code apply} may run
     * while a resync is in flight: the caller buffers the events that arrive during the read and passes them to
     * {@link #replace(JsonNode, List)}, which applies them under the same writer lock (STEP-3, 3a.2).
     *
     * @param response the whole response, with its {@code data} array
     * @return whether the cache was replaced
     */
    public CacheUpdate replace(JsonNode response) {
        return replace(response, List.of());
    }

    /**
     * Replaces the cache with a full read and then applies the events that arrived while it was being read, in
     * arrival order, so none of them is lost. The bridge-ID check is made on the read itself.
     *
     * @param response the whole response, with its {@code data} array
     * @param buffered the events received since the read began
     * @return whether the cache was replaced
     */
    public CacheUpdate replace(JsonNode response, List<CacheEvent> buffered) {
        Map<String, Map<String, JsonNode>> trees = emptyTrees();
        for (JsonNode resource : response.path("data")) {
            String type = resource.path("type").asString("");
            String id = resource.path("id").asString("");
            if (trees.containsKey(type) && !id.isEmpty()) {
                trees.get(type).put(id, resource.deepCopy());
            }
        }
        boolean sameBridge = views.build(trees).bridge().map(BridgeResource::bridgeId)
            .filter(expectedBridgeId::equalsIgnoreCase).isPresent();
        if (!sameBridge) {
            return CacheUpdate.IDENTITY_MISMATCH;
        }
        synchronized (writers) {
            buffered.forEach(event -> applyOne(trees, event));
            state = new State(trees, views.build(trees), state.version() + 1);
        }
        return CacheUpdate.REPLACED;
    }

    /**
     * Applies a batch of events and publishes one new view for the whole batch. An update to a resource the cache
     * has never seen, and any event about a type the client does not keep, is ignored; a batch that changes nothing
     * leaves the view and the version as they were.
     *
     * @param events the events, in arrival order
     * @return the current view
     */
    public CacheView apply(List<CacheEvent> events) {
        synchronized (writers) {
            Map<String, Map<String, JsonNode>> trees = copyOf(state.trees());
            boolean changed = false;
            for (CacheEvent event : events) {
                changed |= applyOne(trees, event);
            }
            if (changed) {
                state = new State(trees, views.build(trees), state.version() + 1);
            }
            return state.view();
        }
    }

    /**
     * Returns how many batches (full reads and event batches) have been published. A caller that reads from the
     * bridge in the background notes it before the read and passes it to {@link #reconcile}.
     *
     * @return the number of batches so far
     */
    public long version() {
        return state.version();
    }

    /**
     * Merges a read of one resource type into the cache: the type's resources become what the bridge listed. If a
     * batch was published since {@code sinceVersion} the read may be older than the cache, so nothing is merged.
     *
     * @param type the resource type that was read, such as {@code grouped_light}
     * @param response the whole response, with its {@code data} array
     * @param sinceVersion {@link #version()} as it was before the read began
     * @return how many resources of that type were added, removed or changed; empty if the read was not merged
     *     (a stale read, an untracked type or a response without a {@code data} array)
     */
    public OptionalInt reconcile(String type, JsonNode response, long sinceVersion) {
        if (!response.path("data").isArray()) {
            return OptionalInt.empty();
        }
        Map<String, JsonNode> fresh = listed(type, response);
        synchronized (writers) {
            State now = state;
            Map<String, JsonNode> current = now.trees().get(type);
            if (now.version() != sinceVersion || current == null) {
                return OptionalInt.empty();
            }
            int differences = differences(current, fresh);
            if (differences > 0) {
                Map<String, Map<String, JsonNode>> trees = copyOf(now.trees());
                trees.put(type, fresh);
                state = new State(trees, views.build(trees), now.version() + 1);
            }
            return OptionalInt.of(differences);
        }
    }

    /**
     * How many differences {@link #reconcile} would find, merging nothing: for a caller that has something to say
     * before the cache holds them.
     *
     * @return the count; empty where that merge would be dropped
     */
    OptionalInt differing(String type, JsonNode response, long sinceVersion) {
        State now = state;
        Map<String, JsonNode> current = now.trees().get(type);
        if (!response.path("data").isArray() || now.version() != sinceVersion || current == null) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(differences(current, listed(type, response)));
    }

    /** The resources of this type that a read lists, by id. */
    private static Map<String, JsonNode> listed(String type, JsonNode response) {
        Map<String, JsonNode> fresh = new LinkedHashMap<>();
        for (JsonNode resource : response.path("data")) {
            String id = resource.path("id").asString("");
            if (type.equals(resource.path("type").asString("")) && !id.isEmpty()) {
                fresh.put(id, resource.deepCopy());
            }
        }
        return fresh;
    }

    private static int differences(Map<String, JsonNode> current, Map<String, JsonNode> fresh) {
        int differences = 0;
        for (Map.Entry<String, JsonNode> entry : fresh.entrySet()) {
            if (!entry.getValue().equals(current.get(entry.getKey()))) {
                differences++;
            }
        }
        for (String id : current.keySet()) {
            if (!fresh.containsKey(id)) {
                differences++;
            }
        }
        return differences;
    }

    /** Applies one event, and returns whether it touched a resource the cache keeps. */
    private static boolean applyOne(Map<String, Map<String, JsonNode>> trees, CacheEvent event) {
        Map<String, JsonNode> ofType = trees.get(event.data().path("type").asString(""));
        String id = event.data().path("id").asString("");
        if (ofType == null || id.isEmpty()) {
            return false;
        }
        return switch (event.kind()) {
            case ADD -> {
                ofType.put(id, event.data().deepCopy());
                yield true;
            }
            case UPDATE -> ofType.computeIfPresent(id, (key, existing) -> DeepMerge.merge(existing, event.data()))
                != null;
            case DELETE -> ofType.remove(id) != null;
        };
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
