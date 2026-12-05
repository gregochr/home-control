package org.gregochr.home.platform.core.state;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * The data of a {@code snapshot} event: the state of every resource of the service.
 *
 * @param resources each resource's path, such as {@code rooms/lounge}, and its state, in path order
 */
public record SnapshotData(Map<String, ResourceState> resources) {

    /** Copies the map, sorted by path. */
    public SnapshotData {
        resources = Collections.unmodifiableMap(new TreeMap<>(resources));
    }
}
