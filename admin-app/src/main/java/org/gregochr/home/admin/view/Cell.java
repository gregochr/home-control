package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One cell of a table that may be a link.
 *
 * @param cellText what the cell says
 * @param cellLinked whether it links anywhere
 * @param cellHref where it links, without its leading slash; empty when it does not
 */
public record Cell(String cellText, boolean cellLinked, String cellHref) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a text is null
     */
    public Cell {
        Objects.requireNonNull(cellText, "cellText");
        Objects.requireNonNull(cellHref, "cellHref");
    }

    /**
     * A cell that says something and goes nowhere.
     *
     * @param text what it says
     * @return the cell
     */
    static Cell plain(String text) {
        return new Cell(text, false, "");
    }

    /**
     * A cell that links.
     *
     * @param text what it says
     * @param href where it links, without its leading slash
     * @return the cell
     */
    static Cell link(String text, String href) {
        return new Cell(text, true, href);
    }
}
