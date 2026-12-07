package org.gregochr.home.sonos.upnp;

import java.util.LinkedHashMap;
import java.util.Map;

/** Reads the body of a NOTIFY: a {@code propertyset} of {@code property} elements, each holding one variable. */
public final class PropertySetParser {

    private PropertySetParser() {
    }

    /**
     * Reads the variables of an event body.
     *
     * @param body the NOTIFY body
     * @return each variable's name and text in document order; the text is unescaped once, so a nested document
     *     such as {@code LastChange} comes out as that document, ready to be parsed on its own
     * @throws XmlRejectedException if the body is rejected or is not a {@code propertyset}
     */
    public static Map<String, String> parse(String body) throws XmlRejectedException {
        XmlNode root = SecureXml.parse(body);
        if (!"propertyset".equals(root.name())) {
            throw new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE);
        }
        Map<String, String> properties = new LinkedHashMap<>();
        for (XmlNode property : root.children("property")) {
            for (XmlNode variable : property.children()) {
                properties.putIfAbsent(variable.name(), variable.text());
            }
        }
        return properties;
    }
}
