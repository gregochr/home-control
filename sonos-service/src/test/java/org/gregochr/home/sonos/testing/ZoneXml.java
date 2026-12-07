package org.gregochr.home.sonos.testing;

import java.net.InetAddress;
import java.util.Map;

/** A {@code GetZoneGroupState} answer for fake speakers on loopback ports, each player in its own group. */
public final class ZoneXml {

    private static final String[] ROOMS = {"Lounge", "Kitchen", "Office", "Den"};

    private ZoneXml() {
    }

    /** The topology document alone. */
    public static String document(Map<Integer, Integer> ports, int... numbers) {
        StringBuilder xml = new StringBuilder("<ZoneGroupState><ZoneGroups>");
        for (int number : numbers) {
            String uuid = FakeIds.PLAYERS.get(number - 1);
            xml.append("<ZoneGroup Coordinator=\"").append(uuid).append("\" ID=\"").append(uuid).append(":1\">")
                .append("<ZoneGroupMember UUID=\"").append(uuid).append("\" Location=\"http://")
                .append(InetAddress.getLoopbackAddress().getHostAddress()).append(':').append(ports.get(number))
                .append("/xml/device_description.xml\" ZoneName=\"").append(ROOMS[(number - 1) % ROOMS.length])
                .append("\" Icon=\"\" Configuration=\"1\" SoftwareVersion=\"0.0.0-0\" SWGen=\"2\" BootSeq=\"12\"/>")
                .append("</ZoneGroup>");
        }
        return xml.append("</ZoneGroups><VanishedDevices></VanishedDevices></ZoneGroupState>").toString();
    }

    /** The SOAP answer carrying the document. */
    public static String answer(Map<Integer, Integer> ports, int... numbers) {
        return SoapAnswers.zoneGroupState(document(ports, numbers));
    }
}
