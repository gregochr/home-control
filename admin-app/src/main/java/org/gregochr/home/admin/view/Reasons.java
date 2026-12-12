package org.gregochr.home.admin.view;

import java.util.Map;
import java.util.Objects;

/**
 * What the Discovery page says about each reason a catalogue gives for an entry having no usable key, in words, and
 * what fixes it. A reason this app does not know has neither: the page then shows only "Unresolved".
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
            "Check the id against the catalogue, or remove the pin."));

    private Reasons() {
    }

    /**
     * Looks a reason up.
     *
     * @param reason the reason as the service gave it
     * @return its words, or empty words for a reason that is not known
     */
    static Words of(String reason) {
        return KNOWN.getOrDefault(reason, UNKNOWN);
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
