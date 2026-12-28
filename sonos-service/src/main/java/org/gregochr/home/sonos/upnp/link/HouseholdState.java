package org.gregochr.home.sonos.upnp.link;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdIds;
import org.gregochr.home.sonos.device.HouseholdStatus;

/** What discovery has settled so far: the confirmed households, the one chosen (fixed once chosen) and how. */
final class HouseholdState {

    private final Set<String> confirmed = new TreeSet<>();
    private final Set<String> ignoredLogged = new HashSet<>();
    private String chosen;
    private HouseholdChoice choice = HouseholdChoice.NONE_FOUND;
    private Discovery discovery = Discovery.NONE;
    private boolean searched;

    synchronized Set<String> confirmed() {
        return new TreeSet<>(confirmed);
    }

    synchronized String chosen() {
        return chosen;
    }

    synchronized void confirm(Set<String> households) {
        confirmed.addAll(households);
    }

    synchronized void apply(HouseholdSelection.Selection selection, Discovery method) {
        choice = selection.choice();
        chosen = selection.chosen();
        discovery = method;
    }

    /** A round of discovery has ended, however it ended. */
    synchronized void searched() {
        searched = true;
    }

    synchronized void none() {
        discovery = Discovery.NONE;
    }

    /**
     * Records that a household was ignored, so it is logged once.
     *
     * @param household the ignored household
     * @return true the first time
     */
    synchronized boolean firstIgnored(String household) {
        return ignoredLogged.add(household);
    }

    synchronized HouseholdStatus status(int playersFound, Known<Boolean> silence, boolean eventingOff) {
        List<String> hashed = confirmed.stream().map(HouseholdIds::hashed).sorted().toList();
        String chosenId = chosen == null ? null : HouseholdIds.hashed(chosen);
        return new HouseholdStatus(discovery, choice, hashed, chosenId, playersFound, silence, eventingOff,
            searched);
    }
}
