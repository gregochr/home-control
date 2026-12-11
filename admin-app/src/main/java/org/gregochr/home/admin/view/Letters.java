package org.gregochr.home.admin.view;

import java.util.Locale;

/** The lettered tile that stands where artwork will go. */
final class Letters {

    private Letters() {
    }

    /**
     * Gives a name's first letter, upper case.
     *
     * @param name a display name
     * @return its first code point in upper case, or {@code ?} for an empty name
     */
    static String of(String name) {
        if (name.isEmpty()) {
            return "?";
        }
        return new String(Character.toChars(name.codePointAt(0))).toUpperCase(Locale.ROOT);
    }
}
