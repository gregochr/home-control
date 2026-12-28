package org.gregochr.home.sonos.room;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.platform.core.state.Unknown;

/**
 * The state of {@code household/home}: what discovery and eventing know, where "found 0 players" and an unresolved
 * name show.
 *
 * @param id the household's hashed id, or null until one is followed
 * @param online the platform's member: true while any player of the household is usable (it answers and does not
 *     refuse the service), so commands to some room can work. The household's command check refuses only when
 *     every player refuses
 * @param playersFound how many visible players the last topology had
 * @param discovery {@code ssdp}, {@code mdns}, {@code seed} or {@code none}
 * @param apiDisabled true while any player refuses the service (a diagnostic; not folded into {@code online})
 * @param eventsSilent true if a subscription has not delivered its first event (check the firewall and
 *     {@code advertise-ip})
 * @param unresolved what matched nothing or collided, as {@code kind/key} labels, sorted
 * @param relay the radio relay: {@code on}, {@code off} or {@code unreachable} (no speaker can connect to it)
 * @param unknown the members the service does not know yet (ADR-0045): they say nothing, whatever they show
 */
public record HomeState(String id, boolean online, int playersFound, String discovery, boolean apiDisabled,
                        boolean eventsSilent, List<String> unresolved, String relay,
                        @JsonInclude(JsonInclude.Include.NON_EMPTY) Unknown unknown) implements ReportsOnline {

    /**
     * Copies the unresolved list.
     *
     * @throws NullPointerException if it is null
     */
    public HomeState {
        unresolved = List.copyOf(unresolved);
    }

    /** The state with the relay off. */
    public HomeState(String id, boolean online, int playersFound, String discovery, boolean apiDisabled,
                     boolean eventsSilent, List<String> unresolved) {
        this(id, online, playersFound, discovery, apiDisabled, eventsSilent, unresolved, "off", Unknown.NONE);
    }

    /**
     * The household's members before its state is built, each said or unknown.
     *
     * @param id the household's hashed id
     * @param online whether any player is usable
     * @param playersFound how many visible players there are
     * @param discovery how the household was found
     * @param apiDisabled whether any player refuses the service
     * @param eventsSilent whether a subscription delivered no event
     * @param unresolved what matched nothing or collided
     * @param relay the radio relay
     */
    public record Said(Known<String> id, Known<Boolean> online, Known<Integer> playersFound, Known<String> discovery,
                       Known<Boolean> apiDisabled, Known<Boolean> eventsSilent, Known<List<String>> unresolved,
                       Known<String> relay) {

        static Said nothing() {
            return new Said(Known.unknown(), Known.unknown(), Known.unknown(), Known.unknown(), Known.unknown(),
                Known.unknown(), Known.unknown(), Known.unknown());
        }
    }

    /**
     * The one way the service makes a state: what is unknown is taken from the members themselves.
     *
     * @param said the members
     * @return the state
     */
    public static HomeState of(Said said) {
        return new HomeState(said.id().orElse(null), said.online().orElse(false), said.playersFound().orElse(0),
            said.discovery().orElse("none"), said.apiDisabled().orElse(false), said.eventsSilent().orElse(false),
            said.unresolved().orElse(List.of()), said.relay().orElse("off"), Unknown.from(HomeState.class, said));
    }

    /**
     * The state before anything is known.
     *
     * @return the state
     */
    public static HomeState initial() {
        return of(Said.nothing());
    }
}
