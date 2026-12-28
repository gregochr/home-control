package org.gregochr.home.hue.catalogue;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.state.Unknown;

/**
 * The reported state of {@code bridge/home} (PLAN 6.1): the bridge's own status.
 *
 * @param id the bridge's opaque id, or null until the first full read
 * @param online the platform's member: whether commands can work, so the event stream has caught up, a catalogue
 *     is built, the bridge's identity verified and it accepts the app key
 * @param tlsFailed whether the bridge's certificate, pin or identity did not verify
 * @param keyRejected whether the bridge refused the app key (HTTP 401 or 403), so the key may have been revoked
 * @param on whether the whole home is on, from the {@code bridge_home} grouped light, or null if unknown
 * @param unresolved what has no usable key, as {@code <kind>/<id>}, and the pins that matched nothing, sorted
 * @param unknown the members the service does not know yet (ADR-0045): they say nothing, whatever they show
 */
public record HomeState(String id, boolean online, boolean tlsFailed, boolean keyRejected, Boolean on,
        List<String> unresolved,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) Unknown unknown) implements ReportsOnline {

    /** A state of which everything is known. */
    public HomeState(String id, boolean online, boolean tlsFailed, boolean keyRejected, Boolean on,
            List<String> unresolved) {
        this(id, online, tlsFailed, keyRejected, on, unresolved, Unknown.NONE);
    }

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
     * The same values, before a first attempt to connect has ended: none of them says anything yet.
     *
     * @return the state with every member unknown
     */
    HomeState beforeAnyAttempt() {
        return new HomeState(id, online, tlsFailed, keyRejected, on, unresolved, initial().unknown());
    }

    /**
     * The state at startup, before anything has been read.
     *
     * @return offline, with nothing known
     */
    public static HomeState initial() {
        return new HomeState(null, false, false, false, null, List.of(), Unknown.of(HomeState.class,
            List.of("id", "online", "tlsFailed", "keyRejected", "on", "unresolved")));
    }
}
