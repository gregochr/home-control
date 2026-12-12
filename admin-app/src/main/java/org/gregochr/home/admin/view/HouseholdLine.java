package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One Sonos household, with the line that makes the service follow it.
 *
 * @param householdText the household in words: its id, its players if known, and whether it is followed now
 * @param householdYaml the {@code household: "id"} line to copy
 */
public record HouseholdLine(String householdText, String householdYaml) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public HouseholdLine {
        Objects.requireNonNull(householdText, "householdText");
        Objects.requireNonNull(householdYaml, "householdYaml");
    }
}
