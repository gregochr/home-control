package org.gregochr.home.sonos.upnp;

import java.util.OptionalInt;

/** Reads a UPnP fault: a SOAP {@code Fault} whose detail holds a {@code UPnPError} with an {@code errorCode}. */
public final class FaultParser {

    private FaultParser() {
    }

    /**
     * Finds the error code of a fault.
     *
     * @param body the body of an HTTP 500 answer
     * @return the code, or empty if the document is well-formed but holds no UPnP error code
     * @throws XmlRejectedException if the body is rejected or is not XML
     */
    public static OptionalInt errorCode(String body) throws XmlRejectedException {
        XmlNode envelope = SecureXml.parse(body);
        String code = envelope.descend("Body", "Fault", "detail", "UPnPError", "errorCode")
            .map(node -> node.text().strip())
            .orElse("");
        try {
            return OptionalInt.of(Integer.parseInt(code));
        } catch (NumberFormatException e) {
            // Not a number: this is a fault with no usable code, which the caller reports as a bad answer.
            return OptionalInt.empty();
        }
    }
}
