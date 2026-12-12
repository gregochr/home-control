package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One choice of a filter: a link that asks for the page with that choice made.
 *
 * @param filterText what it is called
 * @param filterHref the address of the page with this choice, without its leading slash
 * @param filterCurrent whether this is the choice now in force
 */
public record FilterLink(String filterText, String filterHref, boolean filterCurrent) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a text is null
     */
    public FilterLink {
        Objects.requireNonNull(filterText, "filterText");
        Objects.requireNonNull(filterHref, "filterHref");
    }
}
