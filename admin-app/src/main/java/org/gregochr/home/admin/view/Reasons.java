package org.gregochr.home.admin.view;

import java.util.Map;
import java.util.Objects;

/**
 * What the Discovery page says about each reason a catalogue gives for an entry having no usable key, in words, and
 * what fixes it. Every reason sonos-service and hue-service emit is here; one this app does not know has
 * neither, and the page then shows only "Unresolved".
 */
final class Reasons {

    /**
     * What a reason means and how to fix it.
     *
     * @param why the reason in words, or the empty text for a reason that is not known
     * @param fix what fixes it, or the empty text
     */
    record Words(String why, String fix) {

        /**
         * Checks the parts.
         *
         * @throws NullPointerException if a part is null
         */
        Words {
            Objects.requireNonNull(why, "why");
            Objects.requireNonNull(fix, "fix");
        }
    }

    private static final Words UNKNOWN = new Words("", "");

    private static final Map<String, Words> KNOWN = Map.of(
        "collision", new Words("Two devices make the same key from their names, so neither has one.",
            "Pin each of them to a key of your own."),
        "no-key", new Words("Its name makes no usable key.", "Pin it to a key of your own."),
        "no-group", new Words("The room or zone this scene belongs to has no key, so the scene cannot be keyed.",
            "Give the room or zone a key first (pin it); the scene's key then follows, or pin the scene itself."),
        "no-room", new Words("The room this setting names is not among the rooms found.",
            "Correct the key in the configuration, or remove the setting."),
        "pin-unmatched", new Words("No device has the id this pin names.",
            "Check the id against the catalogue, or remove the pin."),
        "ambiguous", new Words("Several households were found and none is chosen, so no room has a key.",
            "Choose one with a household line below."));

    private static final Words UNMATCHED_HOUSEHOLD = new Words("No household has the id this setting names.",
        "Choose a household with a line below, or leave the household blank when only one is found.");

    private Reasons() {
    }

    /**
     * Looks a reason up.
     *
     * @param kind the kind of the entry, since a household that matched nothing has its own words
     * @param reason the reason as the service gave it
     * @return its words, or empty words for a reason that is not known
     */
    static Words of(String kind, String reason) {
        if ("household".equals(kind) && isUnmatchedPin(reason)) {
            return UNMATCHED_HOUSEHOLD;
        }
        return KNOWN.getOrDefault(reason, UNKNOWN);
    }

    /**
     * Says whether a reason is a pin that matches no device.
     *
     * @param reason the reason as the service gave it
     * @return true for {@code pin-unmatched}
     */
    static boolean isUnmatchedPin(String reason) {
        return "pin-unmatched".equals(reason);
    }

    /**
     * Says whether the block writes an entry of this reason: a pin that matches nothing is kept, and an entry that
     * needs a key is a comment. Every other reason leaves the entry out of the block.
     *
     * @param reason the reason as the service gave it
     * @return true for {@code pin-unmatched}, {@code collision} and {@code no-key}
     */
    static boolean inBlock(String reason) {
        return isUnmatchedPin(reason) || needsAKey(reason);
    }

    /**
     * Says whether a reason is one whose fix is to choose a key for the entry.
     *
     * @param reason the reason as the service gave it
     * @return true for {@code collision} and {@code no-key}
     */
    static boolean needsAKey(String reason) {
        return "collision".equals(reason) || "no-key".equals(reason);
    }
}
