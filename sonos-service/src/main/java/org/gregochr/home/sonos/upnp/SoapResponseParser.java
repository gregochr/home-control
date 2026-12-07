package org.gregochr.home.sonos.upnp;

import java.util.LinkedHashMap;
import java.util.Map;

/** Reads the answer to a SOAP action: the response element's children, as names and texts. */
public final class SoapResponseParser {

    private SoapResponseParser() {
    }

    /**
     * Reads a successful answer.
     *
     * @param body the response body
     * @param action the action that was sent
     * @return each output argument's name and text, in document order; the text is unescaped once, so a nested
     *     document (such as {@code ZoneGroupState}) comes out as that document
     * @throws XmlRejectedException if the body is rejected, or is not the response to this action
     */
    public static Map<String, String> parse(String body, Action action) throws XmlRejectedException {
        XmlNode envelope = SecureXml.parse(body);
        XmlNode response = envelope.descend("Body", action.soapName() + "Response")
            .orElseThrow(() -> new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE));
        Map<String, String> out = new LinkedHashMap<>();
        for (XmlNode argument : response.children()) {
            out.putIfAbsent(argument.name(), argument.text());
        }
        return out;
    }
}
