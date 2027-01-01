package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.time.Duration;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.RawHttp;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.ZoneXml;

/** What one fake speaker says in {@link ValuesThroughALossTest}: all that drives that sequence but the clock. */
public final class LossSpeaker {

    private static final String[] ACTIONS = {"GetHouseholdID", "GetZoneGroupState", "GetTransportInfo",
        "GetPositionInfo", "GetMediaInfo", "GetVolume", "GetMute", "GetOutputFixed", "Browse"};

    private LossSpeaker() {
    }

    public static void found(FakeSpeaker speaker, FakeSsdpChannel channel) {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        channel.reply(Duration.ofMillis(100), loopback, Fixtures.text("ssdp/reply.txt")
            .replace("@LOCATION@", "http://" + loopback.getHostAddress() + ":" + speaker.address().getPort()
                + "/xml/device_description.xml")
            .replace("@PLAYER@", FakeIds.PLAYER_1).replace("@HOUSEHOLD@", FakeIds.HOUSEHOLD_1));
    }

    public static void grants(FakeSpeaker speaker, String sid) {
        for (EventService service : EventService.values()) {
            speaker.always(FakeSpeaker.subscribe(GenaClient.path(service)), SubHarness.granted(sid, 1800));
            speaker.always(FakeSpeaker.unsubscribe(GenaClient.path(service)), new FakeSpeaker.Answer(200, ""));
        }
    }

    static void subscriptions(FakeSpeaker speaker, FakeSpeaker.Reply reply) {
        for (EventService service : EventService.values()) {
            speaker.always(FakeSpeaker.subscribe(GenaClient.path(service)), reply);
        }
    }

    static void stopsAnswering(FakeSpeaker speaker) {
        for (String action : ACTIONS) {
            speaker.always(action, new FakeSpeaker.Reset());
        }
        subscriptions(speaker, new FakeSpeaker.Reset());
    }

    /** An event of what plays that is over the listener's cap, which it can only refuse: a gap. */
    static int sendsTooMuch(FakeSpeaker speaker, int port) {
        return post(speaker, port, EventService.AV_TRANSPORT, "uuid:FAKE-SID-1", 0, 256 * 1024 + 1, "");
    }

    /** An event of the sound, saying the volume. */
    static int sendsVolume(FakeSpeaker speaker, int port, long seq, int volume) {
        String change = Fixtures.text("lastchange/rendering-volume.xml")
            .replace("\"Master\" val=\"25\"", "\"Master\" val=\"" + volume + "\"");
        String body = lastChange(change.strip());
        return post(speaker, port, EventService.RENDERING_CONTROL, "uuid:FAKE-SID-1", seq, body.length(), body);
    }

    /** An event of the sound, next in order, that cannot be read: only a full read makes up for it. */
    static int sendsUnreadable(FakeSpeaker speaker, int port, long seq) {
        String body = lastChange("&lt;&lt;not xml");
        return post(speaker, port, EventService.RENDERING_CONTROL, "uuid:FAKE-SID-1", seq, body.length(), body);
    }

    /**
     * The first event of each new subscription, which says everything: the next track of the same album, at the
     * volume given.
     */
    static void sendsFirstEvents(FakeSpeaker speaker, int port, String sid, String track, int volume) {
        sendsFirstEvents(speaker, port, sid, track, volume, EnumSet.allOf(EventService.class));
    }

    /** As the other, for only the services given: a speaker that is not the anchor was asked for only its own. */
    static void sendsFirstEvents(FakeSpeaker speaker, int port, String sid, String track, int volume,
            Set<EventService> services) {
        String album = "x-rincon-cpcontainer:1004206calbum%3a123456789" + track + "?sid=204&amp;flags=1&amp;sn=1";
        String played = Fixtures.text("lastchange/avtransport-queue.xml").strip()
            .replace("x-rincon-queue:RINCON_00000000000101400#0", album)
            .replace("Track 1&lt;", "Track " + track + "&lt;")
            .replace("&lt;/item&gt;", "&lt;upnp:albumArtURI&gt;/getaa?s=" + track
                + "&lt;/upnp:albumArtURI&gt;&lt;/item&gt;")
            .replace("<EnqueuedTransportURIMetaData", "<EnqueuedTransportURI val=\"" + album
                + "\"/><EnqueuedTransportURIMetaData");
        String sound = Fixtures.text("lastchange/rendering-volume.xml").strip()
            .replace("\"Master\" val=\"25\"", "\"Master\" val=\"" + volume + "\"")
            .replace("</InstanceID>", "<Mute channel=\"Master\" val=\"1\"/><OutputFixed val=\"0\"/></InstanceID>");
        Map<EventService, String> bodies = Map.of(EventService.AV_TRANSPORT, lastChange(played),
            EventService.RENDERING_CONTROL, lastChange(sound),
            EventService.ZONE_GROUP_TOPOLOGY, Fixtures.text("propertyset/propertyset-zonegroup.xml").strip(),
            EventService.CONTENT_DIRECTORY, Fixtures.text("propertyset/propertyset-contentdirectory.xml").strip());
        services.forEach(service -> {
            String body = bodies.get(service);
            assertThat(post(speaker, port, service, sid, 0, body.length(), body)).as("%s", service).isEqualTo(200);
        });
    }

    /**
     * The speaker sends the first event of each subscription made of it since it was last looked at, one at a time,
     * with {@code handled} run after each.
     */
    static void greets(FakeSpeaker speaker, int port, String sid, Set<String> greeted, Runnable handled) {
        for (FakeSpeaker.Recorded request : speaker.requests()) {
            String callback = request.headers().get("callback");
            if (request.method().equals("SUBSCRIBE") && callback != null && greeted.add(callback)) {
                Set<EventService> asked = EnumSet.noneOf(EventService.class);
                Arrays.stream(EventService.values())
                    .filter(service -> request.path().equals(GenaClient.path(service))).forEach(asked::add);
                sendsFirstEvents(speaker, port, sid, "1", 20, asked);
                handled.run();
            }
        }
    }

    /** An event of what plays, naming what the queue was filled from. */
    static String playingFrom(String enqueued) {
        return lastChange(Fixtures.text("lastchange/avtransport-queue.xml").strip()
            .replace("<EnqueuedTransportURIMetaData", "<EnqueuedTransportURI val=\"" + enqueued
                + "\"/><EnqueuedTransportURIMetaData"));
    }

    private static String lastChange(String change) {
        return "<e:propertyset xmlns:e=\"urn:schemas-upnp-org:event-1-0\"><e:property><LastChange>"
            + SoapAnswers.escape(change) + "</LastChange></e:property></e:propertyset>";
    }

    /**
     * Sends one NOTIFY and returns the listener's status. The listener answers before it hands the event to the link,
     * on its own thread: a test waits for what the event does before it says anything of what it did or did not do.
     */
    static int post(FakeSpeaker speaker, int port, EventService service, String sid, long seq, int length,
            String body) {
        String callback = speaker.requests().stream()
            .filter(request -> request.method().equals("SUBSCRIBE") && request.headers().containsKey("callback")
                && request.path().equals(GenaClient.path(service)))
            .reduce((earlier, later) -> later).orElseThrow().headers().get("callback");
        String path = callback.substring(callback.indexOf("/notify/"), callback.length() - 1);
        try (RawHttp http = new RawHttp(port)) {
            return http.send(RawHttp.request("NOTIFY", path,
                "Host: " + InetAddress.getLoopbackAddress().getHostAddress() + ":" + port, "NT: upnp:event",
                "NTS: upnp:propchange", "SID: " + sid, "SEQ: " + seq, "Content-Length: " + length) + body)
                .status();
        }
    }

    /** An album loaded, its art and track numbered, at a volume. */
    public static void answers(FakeSpeaker speaker, String track, int volume) {
        speaker.answer("GetHouseholdID", SoapAnswers.response("GetHouseholdID", "DeviceProperties",
            "<CurrentHouseholdID>" + FakeIds.HOUSEHOLD_1 + "</CurrentHouseholdID>"));
        speaker.answer("GetZoneGroupState", ZoneXml.answer(Map.of(1, speaker.address().getPort()), 1));
        speaker.answer("GetTransportInfo", Fixtures.text("soap/transport-info.xml"));
        speaker.answer("GetPositionInfo", Fixtures.text("soap/position-info.xml")
            .replace("Track 1&lt;", "Track " + track + "&lt;")
            .replace("&lt;/item", "&lt;upnp:albumArtURI&gt;/getaa?s=" + track + "&lt;/upnp:albumArtURI&gt;&lt;/item"));
        speaker.answer("GetMediaInfo", SoapAnswers.response("GetMediaInfo", "AVTransport", "<CurrentURI>"
            + SoapAnswers.escape("x-rincon-cpcontainer:1004206calbum%3a123456789" + track + "?sid=204&flags=1&sn=1")
            + "</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>"));
        speaker.answer("GetVolume", Fixtures.text("soap/volume.xml")
            .replaceAll("<CurrentVolume>\\d+<", "<CurrentVolume>" + volume + "<"));
        speaker.answer("GetMute", Fixtures.text("soap/mute.xml"));
        speaker.answer("GetOutputFixed", Fixtures.text("soap/output-fixed.xml"));
        speaker.answer("Browse", SoapAnswers.browse("browse/favourites-page1.xml", 2, 2));
    }
}
