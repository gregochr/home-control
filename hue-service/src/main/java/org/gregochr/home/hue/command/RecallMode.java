package org.gregochr.home.hue.command;

import java.util.Arrays;
import java.util.Optional;

/** How a scene is recalled: the API's {@code mode} and the bridge's {@code recall.action}. */
public enum RecallMode {

    /** The default: the bridge decides, as the Hue app's scene button does. */
    ACTIVE("active", "active"),
    /** A dynamic scene stops animating. */
    STATIC("static", "static"),
    /** A dynamic scene starts its dynamics. */
    DYNAMIC("dynamic", "dynamic_palette");

    private final String wire;
    private final String action;

    RecallMode(String wire, String action) {
        this.wire = wire;
        this.action = action;
    }

    /**
     * Returns the bridge's {@code recall.action}.
     *
     * @return {@code active}, {@code static} or {@code dynamic_palette}
     */
    public String action() {
        return action;
    }

    /**
     * Reads the API's {@code mode}.
     *
     * @param text the text from a request body
     * @return the mode, or empty if the text is not one
     */
    public static Optional<RecallMode> parse(String text) {
        return Arrays.stream(values()).filter(mode -> mode.wire.equals(text)).findFirst();
    }
}
