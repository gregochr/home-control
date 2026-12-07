package org.gregochr.home.sonos.room;

import java.util.List;

/**
 * The state of {@code household/home}: what discovery and eventing know, where "found 0 players" and an unresolved
 * name show.
 *
 * @param id the household's hashed id, or null until one is followed
 * @param online true while any player of the household is online
 * @param playersFound how many visible players the last topology had
 * @param discovery {@code ssdp}, {@code seed} or {@code none}
 * @param apiDisabled true while any player refuses the service
 * @param eventsSilent true if a subscription has not delivered its first event (check the firewall and
 *     {@code advertise-ip})
 * @param unresolved what matched nothing or collided, as {@code kind/key} labels, sorted
 */
public record HomeState(String id, boolean online, int playersFound, String discovery, boolean apiDisabled,
                        boolean eventsSilent, List<String> unresolved) {

    /**
     * Copies the unresolved list.
     *
     * @throws NullPointerException if it is null
     */
    public HomeState {
        unresolved = List.copyOf(unresolved);
    }

    /**
     * The state before anything is known.
     *
     * @return the state
     */
    public static HomeState initial() {
        return new HomeState(null, false, 0, "none", false, false, List.of());
    }
}
