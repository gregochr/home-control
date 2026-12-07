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
     */
    public SoapArg {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
    }
}
