package org.gregochr.home.sonos.upnp;

import java.util.Objects;

/**
 * One argument of a SOAP action. The writer escapes the value exactly once.
 *
 * @param name the argument's name
 * @param value the argument's value
 */
public record SoapArg(String name, String value) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     * @throws IllegalArgumentException if the value holds a character that XML 1.0 cannot carry, which no escaping
     *     can fix (a caller can answer 400)
     */
    public SoapArg {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
        boolean legal = value.codePoints().allMatch(SoapArg::isXmlChar);
        if (!legal) {
            throw new IllegalArgumentException("A SOAP argument holds a character XML 1.0 cannot carry");
        }
    }

    private static boolean isXmlChar(int c) {
        return c == '\t' || c == '\n' || c == '\r' || c >= 0x20 && c <= 0xD7FF || c >= 0xE000 && c <= 0xFFFD
            || c >= 0x10000 && c <= 0x10FFFF;
    }
}
