package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One service's dot in the sidebar.
 *
 * @param dotName the service's name
 * @param dotTone the CSS class suffix of its colour
 * @param dotLabel what the dot says in words: Online, Offline, Unreachable, Up, Down or Unknown
 */
public record Dot(String dotName, String dotTone, String dotLabel) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public Dot {
        Objects.requireNonNull(dotName, "dotName");
        Objects.requireNonNull(dotTone, "dotTone");
        Objects.requireNonNull(dotLabel, "dotLabel");
    }

    static Dot of(String name, Tone tone, String label) {
        return new Dot(name, tone.css(), label);
    }
}
