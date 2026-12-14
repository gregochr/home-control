package org.gregochr.home.sonos.device;

import java.util.Locale;

/** Whether, and for which hosts, art may be fetched from outside hosts ({@code sonos.art.outside}, ADR-0032). */
public enum OutsideMode {
    /** Any public host that passes the host and address rules. The default. */
    ANY,
    /** Only the hosts named in {@code sonos.art.outside-hosts}, matched exactly. An empty list means none. */
    LISTED,
    /** No outside art at all. */
    OFF;

    /**
     * Reads the configured word.
     *
     * @param text {@code any}, {@code listed} or {@code off}, in any case, or null or blank for the default
     * @return the mode
     * @throws IllegalArgumentException if the word is anything else
     */
    public static OutsideMode parse(String text) {
        if (text == null || text.isBlank()) {
            return ANY;
        }
        return switch (text.strip().toLowerCase(Locale.ROOT)) {
            case "any" -> ANY;
            case "listed" -> LISTED;
            case "off" -> OFF;
            default -> throw new IllegalArgumentException("sonos.art.outside must be any, listed or off");
        };
    }
}
