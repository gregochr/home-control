package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * A filter in force that has no list of choices, the client or the resource, with the link that removes it.
 *
 * @param activeText what it says, such as {@code client: deck}
 * @param activeHref the address of the page without it, without its leading slash
 */
public record ActiveFilter(String activeText, String activeHref) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a text is null
     */
    public ActiveFilter {
        Objects.requireNonNull(activeText, "activeText");
        Objects.requireNonNull(activeHref, "activeHref");
    }
}
