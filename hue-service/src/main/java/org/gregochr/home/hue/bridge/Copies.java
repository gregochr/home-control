package org.gregochr.home.hue.bridge;

import java.util.List;

/** Small helpers for the model records. */
final class Copies {

    private Copies() {
    }

    /**
     * Copies a list the bridge may have left out.
     *
     * @param list the list, or null
     * @param <T> the element type
     * @return an immutable copy; empty for null
     */
    static <T> List<T> list(List<T> list) {
        return list == null ? List.of() : List.copyOf(list);
    }
}
