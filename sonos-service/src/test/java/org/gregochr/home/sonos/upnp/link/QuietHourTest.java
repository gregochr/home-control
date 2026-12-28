package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.StateLock;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.RawHttp;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.junit.jupiter.api.Test;

/**
 * The whole link and the room states over one speaker on a manual clock: an hour in which nothing changes, with the
 * subscriptions renewed in time, the probe and the sweeps running, names nothing unknown and sends no event.
 */
class QuietHourTest {

    private static final String SID = "uuid:FAKE-SID-1";

    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final FakeSsdpChannel channel = new FakeSsdpChannel(clock);
    private final RecordingReports sink = new RecordingReports();

    private static void answering(FakeSpeaker speaker) {
        LinkRig.answerEverything(speaker);
        speaker.answer("GetHouseholdID", SoapAnswers.response("GetHouseholdID", "DeviceProperties",
            "<CurrentHouseholdID>" + FakeIds.HOUSEHOLD_1 + "</CurrentHouseholdID>"));
        speaker.answer("GetZoneGroupState", ZoneXml.answer(Map.of(1, speaker.address().getPort()), 1));
        for (EventService service : EventService.values()) {
            speaker.always(FakeSpeaker.subscribe(GenaClient.path(service)), granted(SID, 1800));
            speaker.always(FakeSpeaker.unsubscribe(GenaClient.path(service)), new FakeSpeaker.Answer(200, ""));
        }
    }

    private static List<FakeSpeaker.Recorded> subscribes(FakeSpeaker speaker) {
        return speaker.requests().stream().filter(request -> request.method().equals("SUBSCRIBE")).toList();
    }

    /** Sends the first event of every new subscription, as a speaker does. */
    private static void firstEvents(FakeSpeaker speaker, int port) {
        String host = InetAddress.getLoopbackAddress().getHostAddress() + ":" + port;
        for (FakeSpeaker.Recorded subscribe : subscribes(speaker)) {
            String callback = subscribe.headers().get("callback");
            String path = callback.substring(callback.indexOf("/notify/"), callback.length() - 1);
            String body = Fixtures.text("propertyset/propertyset-lastchange.xml");
            try (RawHttp http = new RawHttp(port)) {
                http.send(RawHttp.request("NOTIFY", path, "Host: " + host, "NT: upnp:event",
                    "NTS: upnp:propchange", "SID: " + SID, "SEQ: 0", "Content-Length: " + body.length()) + body);
            }
        }
    }

    @Test
    void anHourOfNormalRenewalsSendsNoEvent() {
        try (FakeSpeaker speaker = FakeSpeaker.start()) {
            answering(speaker);
            InetAddress loopback = InetAddress.getLoopbackAddress();
            channel.reply(Duration.ofMillis(100), loopback, Fixtures.text("ssdp/reply.txt")
                .replace("@LOCATION@", "http://" + loopback.getHostAddress() + ":" + speaker.address().getPort()
                    + "/xml/device_description.xml")
                .replace("@PLAYER@", FakeIds.PLAYER_1).replace("@HOUSEHOLD@", FakeIds.HOUSEHOLD_1));
            LinkSettings settings = new LinkSettings("", Optional.of(loopback), target -> Optional.empty(),
                new InetSocketAddress(loopback, 0), List.of(), TestTimings.normal(), TestPatience.SOCKET,
                Optional.empty());
            SonosLink link = SonosLink.create(settings, new LinkClocks(clock, clock.ticker()), scheduler,
                Runnable::run, channel, new SpeakerAddresses(),
                address -> address.getPort() == speaker.address().getPort());
            RoomStates states = new RoomStates(link.transport(), sink, TestSettings.defaults(), StateLock.plain());
            link.transport().addListener(states);
            states.start();
            try {
                link.start();
                scheduler.advance(Duration.ofSeconds(5));
                firstEvents(speaker, link.eventPort());
                states.favouritesLoaded(List.of());
                scheduler.advance(Duration.ofMinutes(11));
                Map<ResourceId, Object> settled = sink.latest();
                int reported = sink.reports().size();
                int subscribed = subscribes(speaker).size();

                scheduler.advance(Duration.ofHours(1));

                assertThat(subscribes(speaker)).as("renewed in the hour").hasSizeGreaterThan(subscribed);
                assertThat(sink.reports().subList(reported, sink.reports().size()))
                    .allSatisfy(report -> assertThat(report.state()).isEqualTo(settled.get(report.resource())));
                assertThat(sink.latest()).isEqualTo(settled);
                assertThat(settled.values()).filteredOn(RoomState.class::isInstance).singleElement()
                    .satisfies(state -> assertThat(((RoomState) state).unknown().names())
                        .doesNotContain("volume", "playback", "members"));
            } finally {
                link.close();
            }
        }
    }
}
