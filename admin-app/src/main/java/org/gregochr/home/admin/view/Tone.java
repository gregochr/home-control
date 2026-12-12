package org.gregochr.home.admin.view;

/** The colour class of a dot or a pill; the stylesheet gives each a colour and the text always says the same. */
public enum Tone {
    /** Working as it should. */
    GOOD("good"),
    /** Working, with something to look at. */
    WARN("warn"),
    /** Not working. */
    BAD("bad"),
    /** Nothing is wrong and nothing is happening. */
    OFF("off");

    private final String css;

    Tone(String css) {
        this.css = css;
    }

    /**
     * Gives the CSS class suffix.
     *
     * @return {@code good}, {@code warn}, {@code bad} or {@code off}
     */
    public String css() {
        return css;
    }
}
