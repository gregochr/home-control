package org.gregochr.home.sonos.state.model;

import java.net.InetAddress;

import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SoapAnswers;

/** What a speaker answers and sends, in the words of the real ones. */
final class Bodies {

    private Bodies() {
    }

    static String enqueued(World.Speaker s) {
        return s.leader == s.number && s.media == World.Media.QUEUE_FAV ? World.CONTAINER : "";
    }

    static String didl(String title) {
        return "<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
            + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" "
            + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\"><item id=\"-1\" parentID=\"-1\" "
            + "restricted=\"true\">" + element("dc:title", title) + "<upnp:albumArtURI>/getaa?s=1&amp;u=a"
            + "</upnp:albumArtURI><upnp:class>object.item.audioItem.musicTrack</upnp:class></item></DIDL-Lite>";
    }

    /** Built from its parts, so that the scan of the fixtures reads no name out of the code. */
    private static String element(String name, String value) {
        return "<" + name + ">" + value + "</" + name + ">";
    }

    static String answer(World world, World.Speaker s, String action) {
        String av = "AVTransport";
        String rc = "RenderingControl";
        return switch (action) {
            case "GetTransportInfo" -> SoapAnswers.response(action, av, "<CurrentTransportState>"
                + (s.playing ? "PLAYING" : "PAUSED_PLAYBACK") + "</CurrentTransportState><CurrentTransportStatus>OK"
                + "</CurrentTransportStatus><CurrentSpeed>1</CurrentSpeed>");
            case "GetMediaInfo" -> SoapAnswers.response(action, av, "<NrTracks>1</NrTracks><CurrentURI>"
                + SoapAnswers.escape(world.uri(s)) + "</CurrentURI><CurrentURIMetaData>"
                + SoapAnswers.escape(didl("Station"))
                + "</CurrentURIMetaData>");
            case "GetPositionInfo" -> SoapAnswers.response(action, av, "<Track>1</Track><TrackURI>" + World.HTTP
                + "</TrackURI><TrackMetaData>" + SoapAnswers.escape(didl("Track")) + "</TrackMetaData>");
            case "GetVolume" -> SoapAnswers.response(action, rc, "<CurrentVolume>" + s.volume + "</CurrentVolume>");
            case "GetMute" -> SoapAnswers.response(action, rc, "<CurrentMute>" + (s.muted ? 1 : 0) + "</CurrentMute>");
            case "GetOutputFixed" -> SoapAnswers.response(action, rc, "<CurrentFixed>0</CurrentFixed>");
            case "GetZoneGroupState" -> SoapAnswers.zoneGroupState(topology(world));
            case "Browse" -> favourites(world);
            default -> throw new IllegalStateException(action);
        };
    }

    private static String favourites(World world) {
        StringBuilder didl = new StringBuilder("<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
            + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" "
            + "xmlns:r=\"urn:schemas-rinconnetworks-com:metadata-1-0/\" "
            + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">");
        didl.append(favourite(1, "Radio One", World.RADIO));
        if (world.secondFavourite) {
            didl.append(favourite(2, "Playlist Two", World.CONTAINER));
        }
        world.answeredTwin = world.twinFavourite;
        if (world.twinFavourite) {
            didl.append(favourite(3, "Radio Twin", World.RADIO));
        }
        int count = 1 + (world.secondFavourite ? 1 : 0) + (world.twinFavourite ? 1 : 0);
        return SoapAnswers.browseOf(didl.append("</DIDL-Lite>").toString(), count, count);
    }

    private static String favourite(int number, String title, String uri) {
        return "<item id=\"FV:2/" + number + "\" parentID=\"FV:2\" restricted=\"false\">" + element("dc:title", title)
            + "<upnp:class>object.itemobject.item.sonos-favorite</upnp:class><res>"
            + SoapAnswers.escape(uri) + "</res><r:type>instantPlay</r:type></item>";
    }

    private static String topology(World world) {
        StringBuilder xml = new StringBuilder("<ZoneGroupState><ZoneGroups>");
        for (World.Speaker head : world.speakers) {
            if (!head.present || !head.listed || head.leader != head.number) {
                continue;
            }
            String uuid = FakeIds.PLAYERS.get(head.number - 1);
            xml.append("<ZoneGroup Coordinator=\"").append(uuid).append("\" ID=\"").append(uuid).append(":1\">");
            for (World.Speaker member : world.speakers) {
                if (member.present && member.listed && member.leader == head.number) {
                    xml.append("<ZoneGroupMember UUID=\"").append(FakeIds.PLAYERS.get(member.number - 1))
                        .append("\" Location=\"http://").append(InetAddress.getLoopbackAddress().getHostAddress())
                        .append(':').append(World.PORT + member.number)
                        .append("/xml/device_description.xml\" ZoneName=\"")
                        .append(World.ROOMS[member.number - 1]).append("\" Icon=\"\" Configuration=\"1\" "
                            + "SoftwareVersion=\"0.0.0-0\" SWGen=\"2\" BootSeq=\"").append(member.boot).append("\"/>");
                }
            }
            xml.append("</ZoneGroup>");
        }
        return xml.append("</ZoneGroups><VanishedDevices></VanishedDevices></ZoneGroupState>").toString();
    }
}
