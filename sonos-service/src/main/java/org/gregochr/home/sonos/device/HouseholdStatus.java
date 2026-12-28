package org.gregochr.home.sonos.device;

import org.gregochr.home.platform.core.state.Known;
import java.util.List;
import java.util.Objects;

/**
 * What discovery and eventing know, for {@code household/home} and the catalogue.
 *
 * @param discovery how the household was found
 * @param choice which household is followed, if any
 * @param households the hashed ids of every confirmed household, so an owner can pin one
 * @param chosen the hashed id of the household that is followed, or null while none is
 * @param playersFound the number of visible players in the last topology
 * @param silence whether eventing is off or any subscription has not delivered its first event; unknown until there
 *     is a subscription
 * @param eventingOff true when no local address could be chosen, so no SUBSCRIBE is sent
 * @param searched whether a first round of discovery has ended, however it ended; until then nothing above says
 *     anything
 */
public record HouseholdStatus(Discovery discovery, HouseholdChoice choice, List<String> households,
                              String chosen, int playersFound, Known<Boolean> silence, boolean eventingOff,
                              boolean searched) {

    /**
     * The status once discovery has had a round.
     *
     * @param discovery how the household was found
     * @param choice which household is followed
     * @param households every confirmed household
     * @param chosen the one followed, or null
     * @param playersFound the visible players
     * @param eventsSilent whether a subscription has not delivered
     * @param eventingOff whether eventing is off
     */
    public HouseholdStatus(Discovery discovery, HouseholdChoice choice, List<String> households, String chosen,
                           int playersFound, boolean eventsSilent, boolean eventingOff) {
        this(discovery, choice, households, chosen, playersFound, Known.of(eventsSilent), eventingOff, true);
    }

    /**
     * A status of which everything is said.
     *
     * @param discovery how the household was found
     * @param choice which household is followed
     * @param households every confirmed household
     * @param chosen the one followed, or null
     * @param playersFound the visible players
     * @param eventsSilent whether a subscription has not delivered
     * @param eventingOff whether eventing is off
     * @param searched whether a first round has ended
     */
    public HouseholdStatus(Discovery discovery, HouseholdChoice choice, List<String> households, String chosen,
                           int playersFound, boolean eventsSilent, boolean eventingOff, boolean searched) {
        this(discovery, choice, households, chosen, playersFound, Known.of(eventsSilent), eventingOff, searched);
    }

    /**
     * Whether a subscription is silent.
     *
     * @return true only if one is known to be
     */
    public boolean eventsSilent() {
        return silence.orElse(false);
    }

    /**
     * Copies the households.
     *
     * @throws NullPointerException if a part is null
     */
    public HouseholdStatus {
        Objects.requireNonNull(discovery, "discovery");
        Objects.requireNonNull(choice, "choice");
        households = List.copyOf(households);
    }
}
