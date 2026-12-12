package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One labelled value, in a health card or in the detail panel.
 *
 * @param factLabel what it is
 * @param factValue what it says
 * @param factTone the CSS class suffix of its colour, or empty for none
 * @param factLinked whether the value links anywhere
 * @param factHref where it links, without its leading slash; empty when it does not
 */
public record Fact(String factLabel, String factValue, String factTone, boolean factLinked, String factHref) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a text is null
     */
    public Fact {
        Objects.requireNonNull(factLabel, "factLabel");
        Objects.requireNonNull(factValue, "factValue");
        Objects.requireNonNull(factTone, "factTone");
        Objects.requireNonNull(factHref, "factHref");
    }

    /**
     * A fact with no colour and no link.
     *
     * @param label what it is
     * @param value what it says
     * @return the fact
     */
    static Fact of(String label, String value) {
        return new Fact(label, value, "", false, "");
    }

    /**
     * A fact with a colour.
     *
     * @param label what it is
     * @param value what it says
     * @param tone its colour
     * @return the fact
     */
    static Fact of(String label, String value, Tone tone) {
        return new Fact(label, value, tone.css(), false, "");
    }

    /**
     * A fact that links.
     *
     * @param label what it is
     * @param value what it says
     * @param href where it links, without its leading slash
     * @return the fact
     */
    static Fact link(String label, String value, String href) {
        return new Fact(label, value, "", true, href);
    }
}
