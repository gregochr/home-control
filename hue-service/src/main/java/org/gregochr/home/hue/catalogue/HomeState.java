package org.gregochr.home.hue.catalogue;

import java.util.List;

/**
 * The reported state of {@code bridge/home} (PLAN 6.1): the bridge's own status.
 *
 * @param id the bridge's opaque id, or null until the first full read
 * @param online whether the event stream has caught up and nothing has failed since
 * @param tlsFailed whether the bridge's certificate, pin or identity did not verify
 * @param keyRejected whether the bridge refused the app key (HTTP 401 or 403), so the key may have been revoked
 * @param on whether the whole home is on, from the {@code bridge_home} grouped light, or null if unknown
 * @param unresolved what has no usable key, as {@code <kind>/<id>}, and the pins that matched nothing, sorted
 */
public record HomeState(String id, boolean online, boolean tlsFailed, boolean keyRejected, Boolean on,
        List<String> unresolved) {

    /**
     * Copies the list.
     *
     * @param id the id
     * @param online the online flag
     * @param tlsFailed the TLS flag
     * @param keyRejected the app-key flag
     * @param on the on flag
     * @param unresolved the unresolved list
     */
    public HomeState {
        unresolved = List.copyOf(unresolved);
    }

    /**
     * The state at startup, before anything has been read.
     *
     * @return offline, with nothing known
     */
    public static HomeState initial() {
        return new HomeState(null, false, false, false, null, List.of());
    }
}
