package org.gregochr.home.sonos.upnp.link;

import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdIds;

/**
 * Chooses the household to follow (PLAN 5.3), from the households a TCP {@code GetHouseholdID} has confirmed.
 *
 * <p>With a pin (a hashed id), the household that hashes to it is chosen, or none if nothing does. With no pin, the
 * only household found is chosen; several leave every room unresolved. Once a household is chosen it is fixed: it
 * is returned unchanged whatever is found later, and the ones that appeared since are reported so the caller can
 * log them once.
 */
public final class HouseholdSelection {

    /**
     * The outcome of a choice.
     *
     * @param choice what happened
     * @param chosen the raw id of the household to follow, or null if none is chosen
     * @param ignored the confirmed households that are not the chosen one
     */
    public record Selection(HouseholdChoice choice, String chosen, Set<String> ignored) {

        /**
         * Copies the ignored ids.
         *
         * @throws NullPointerException if a part is null
         */
        public Selection {
            ignored = Set.copyOf(ignored);
        }
    }

    private HouseholdSelection() {
    }

    /**
     * Chooses.
     *
     * @param pin the configured hashed household id, or blank
     * @param confirmed the raw ids of every confirmed household
     * @param alreadyChosen the raw id chosen earlier, or null
     * @return the selection
     */
    public static Selection select(String pin, Collection<String> confirmed, String alreadyChosen) {
        Set<String> all = new TreeSet<>(confirmed);
        if (alreadyChosen != null) {
            return new Selection(HouseholdChoice.CHOSEN, alreadyChosen, without(all, alreadyChosen));
        }
        if (pin != null && !pin.isBlank()) {
            return all.stream().filter(id -> HouseholdIds.hashed(id).equals(pin)).findFirst()
                .map(id -> new Selection(HouseholdChoice.CHOSEN, id, without(all, id)))
                .orElseGet(() -> new Selection(HouseholdChoice.PIN_UNMATCHED, null, Set.of()));
        }
        if (all.isEmpty()) {
            return new Selection(HouseholdChoice.NONE_FOUND, null, Set.of());
        }
        if (all.size() == 1) {
            String only = all.iterator().next();
            return new Selection(HouseholdChoice.CHOSEN, only, Set.of());
        }
        return new Selection(HouseholdChoice.AMBIGUOUS, null, Set.of());
    }

    /**
     * Whether a household is one {@link #select} could choose, given what is already settled: the one chosen
     * earlier, else the one the pin names, else any. A search that has found only households that are not wanted has
     * not found the household yet, and goes on to the next way of looking.
     *
     * @param pin the configured hashed household id, or blank
     * @param alreadyChosen the raw id chosen earlier, or null
     * @param household the raw id of a confirmed household
     * @return true if the household may be the one followed
     */
    public static boolean wanted(String pin, String alreadyChosen, String household) {
        if (alreadyChosen != null) {
            return alreadyChosen.equals(household);
        }
        return pin == null || pin.isBlank() || HouseholdIds.hashed(household).equals(pin);
    }

    /**
     * Whether nothing settles the choice yet: no household chosen earlier and no pin. The first household found is
     * then the one followed, so a search looks everywhere before it is trusted.
     *
     * @param pin the configured hashed household id, or blank
     * @param alreadyChosen the raw id chosen earlier, or null
     * @return true if any household found would do
     */
    public static boolean open(String pin, String alreadyChosen) {
        return alreadyChosen == null && (pin == null || pin.isBlank());
    }

    private static Set<String> without(Set<String> all, String chosen) {
        Set<String> rest = new TreeSet<>(all);
        rest.remove(chosen);
        return rest;
    }
}
