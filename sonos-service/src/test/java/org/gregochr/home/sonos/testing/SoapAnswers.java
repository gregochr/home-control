package org.gregochr.home.sonos.testing;

/** Builds SOAP answers around fixtures whose text must be escaped once for the envelope. */
public final class SoapAnswers {

    private SoapAnswers() {
    }

    /** Escapes text for an XML text node, once. */
    public static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Escapes text for a double-quoted XML attribute, once. */
    public static String attribute(String text) {
        return escape(text).replace("\"", "&quot;");
    }

    /** A {@code Browse} response whose {@code Result} is a DIDL fixture. */
    public static String browse(String didlFixture, int numberReturned, int totalMatches) {
        return browseOf(Fixtures.text(didlFixture), numberReturned, totalMatches);
    }

    /** A {@code Browse} response whose {@code Result} is the given DIDL text. */
    public static String browseOf(String didl, int numberReturned, int totalMatches) {
        return response("Browse", "ContentDirectory", "<Result>" + escape(didl) + "</Result>"
            + "<NumberReturned>" + numberReturned + "</NumberReturned>"
            + "<TotalMatches>" + totalMatches + "</TotalMatches><UpdateID>1</UpdateID>");
    }

    /** A {@code GetZoneGroupState} response carrying a topology document. */
    public static String zoneGroupState(String topologyXml) {
        return response("GetZoneGroupState", "ZoneGroupTopology",
            "<ZoneGroupState>" + escape(topologyXml) + "</ZoneGroupState>");
    }

    /** A response with arguments already written as XML. */
    public static String response(String action, String service, String arguments) {
        return "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\">"
            + "<s:Body><u:" + action + "Response xmlns:u=\"urn:schemas-upnp-org:service:" + service + ":1\">"
            + arguments + "</u:" + action + "Response></s:Body></s:Envelope>";
    }
}
