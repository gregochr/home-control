package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import java.util.concurrent.TimeUnit;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.room.HomeState;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * ADR-0045's rules through the whole link and the room states, over one speaker on a manual clock: what a source
 * that is live, refused, silent or failing does to what a client is told. The listener has threads of its own, so the
 * link's executor is {@link LossRig.Gate}, drained by the test's thread.
 */
@Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class LinkRulesTest {

    private static final String SID = "uuid:FAKE-SID-1";
    private static final ResourceId ROOM = SonosKinds.room(ResourceKey.of("lounge"));

    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final FakeSsdpChannel channel = new FakeSsdpChannel(clock);
    private final RecordingReports sink = new RecordingReports();
    private final LossRig.Gate gate = new LossRig.Gate(false);
    private FakeSpeaker speaker;
    private SonosLink link;
    private RoomStates states;

    @BeforeEach
    @Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void build() {
        speaker = FakeSpeaker.start();
        LinkRig.answerEverything(speaker);
        speaker.answer("GetHouseholdID", SoapAnswers.response("GetHouseholdID", "DeviceProperties",
            "<CurrentHouseholdID>" + FakeIds.HOUSEHOLD_1 + "</CurrentHouseholdID>"));
        speaker.answer("GetZoneGroupState", ZoneXml.answer(Map.of(1, speaker.address().getPort()), 1));
        for (EventService service : EventService.values()) {
            speaker.always(FakeSpeaker.subscribe(GenaClient.path(service)), granted(SID, 1800));
            speaker.always(FakeSpeaker.unsubscribe(GenaClient.path(service)), new FakeSpeaker.Answer(200, ""));
        }
    }

    @AfterEach
    @Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void stop() {
        gate.open();
        link.close();
        speaker.close();
    }

    private void start() {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        channel.reply(Duration.ofMillis(100), loopback, Fixtures.text("ssdp/reply.txt")
            .replace("@LOCATION@", "http://" + loopback.getHostAddress() + ":" + speaker.address().getPort()
                + "/xml/device_description.xml")
            .replace("@PLAYER@", FakeIds.PLAYER_1).replace("@HOUSEHOLD@", FakeIds.HOUSEHOLD_1));
        LinkSettings settings = new LinkSettings("", Optional.of(loopback), target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), List.of(), TestTimings.normal(), TestPatience.SOCKET,
            Optional.empty());
        link = SonosLink.create(settings, new LinkClocks(clock, clock.ticker()), scheduler, gate, channel,
            new SpeakerAddresses(), address -> address.getPort() == speaker.address().getPort());
        states = new RoomStates(link.transport(), sink, TestSettings.defaults(), StateLock.plain());
        link.transport().addListener(states);
        states.start();
        link.start();
        advance(Duration.ofSeconds(5));
        states.favouritesLoaded(List.of());
    }

    /** Passes the time a second at a time, running after each what it set going. */
    private void advance(Duration time) {
        gate.drain();
        for (long second = 0; second < time.toSeconds(); second++) {
            scheduler.advance(Duration.ofSeconds(1));
            gate.drain();
        }
    }

    private List<FakeSpeaker.Recorded> subscribes() {
        return speaker.requests().stream().filter(request -> request.method().equals("SUBSCRIBE")).toList();
    }

    /** Sends an event on every subscription of a service, as a speaker does; its first has SEQ 0. */
    private void event(EventService service, long seq) {
        String host = InetAddress.getLoopbackAddress().getHostAddress() + ":" + link.eventPort();
        for (FakeSpeaker.Recorded subscribe : subscribes()) {
            String callback = subscribe.headers().get("callback");
            if (callback != null && subscribe.path().equals(GenaClient.path(service))) {
                String path = callback.substring(callback.indexOf("/notify/"), callback.length() - 1);
                String body = Fixtures.text("propertyset/propertyset-lastchange.xml");
                try (RawHttp http = new RawHttp(link.eventPort())) {
                    http.send(RawHttp.request("NOTIFY", path, "Host: " + host, "NT: upnp:event",
                        "NTS: upnp:propchange", "SID: " + SID, "SEQ: " + seq, "Content-Length: " + body.length())
                        + body);
                    http.status();
                }
                // the listener answers a NOTIFY before it has handed it over
                Eventually.await("the event to be handed over", link::listenerIdle);
                gate.drain();
            }
        }
    }

    private void firstEvents() {
        for (EventService service : EventService.values()) {
            event(service, 0);
        }
        assertThat(unknown()).doesNotContain("volume", "playback", "members");
    }

    private RoomState room() {
        RoomState room = (RoomState) sink.latest().get(ROOM);
        assertThat(room).as("the room among %s", sink.latest().keySet()).isNotNull();
        return room;
    }

    private HomeState home() {
        return (HomeState) sink.latest().get(SonosKinds.HOME);
    }

    private List<String> unknown() {
        return room().unknown().names();
    }

    /** How often a member of the room went from said to unknown or back, over the reports since a point. */
    private int turns(String member, int since) {
        List<Boolean> seen = new ArrayList<>();
        sink.reports().stream().skip(since).filter(report -> report.resource().equals(ROOM))
            .map(report -> ((RoomState) report.state()).unknown().names().contains(member))
            .forEach(now -> {
                if (seen.isEmpty() || seen.getLast() != now) {
                    seen.add(now);
                }
            });
        return Math.max(0, seen.size() - 1);
    }

    private void volumeIs(int level) {
        speaker.answer("GetVolume", SoapAnswers.response("GetVolume", "RenderingControl",
            "<CurrentVolume>" + level + "</CurrentVolume>"));
    }

    @Test
    void anHourOfNormalRenewalsSendsNoEvent() {
        start();
        firstEvents();
        advance(Duration.ofMinutes(11));
        Map<ResourceId, Object> settled = sink.latest();
        int reported = sink.reports().size();
        int subscribed = subscribes().size();

        advance(Duration.ofHours(1));

        assertThat(subscribes()).as("renewed in the hour").hasSizeGreaterThan(subscribed);
        assertThat(sink.reports().subList(reported, sink.reports().size()))
            .allSatisfy(report -> assertThat(report.state()).isEqualTo(settled.get(report.resource())));
        assertThat(sink.latest()).isEqualTo(settled);
        assertThat(unknown()).doesNotContain("volume", "playback", "members");
        assertThat(home().unknown().names()).doesNotContain("eventsSilent");
        assertThat(home().eventsSilent()).isFalse();
        assertThat(link.browsedUnderALiveSubscription()).isTrue();
    }

    @Test
    void beforeAnySpeakerIsFoundWhetherEventsArriveIsUnknown() {
        speaker.fail("GetHouseholdID", 500, "");

        start();

        assertThat(home().unknown().names()).contains("eventsSilent");
        assertThat(link.browsedUnderALiveSubscription()).as("no speaker to hear them from").isFalse();
    }

    @Test
    void aRefusedRenewalKeepsTheVolumeUnknownWhateverIsReadAndSaysSoOnce() {
        start();
        firstEvents();
        advance(Duration.ofMinutes(11));
        assertThat(unknown()).doesNotContain("volume");
        int reported = sink.reports().size();
        speaker.fail(FakeSpeaker.subscribe(GenaClient.path(EventService.RENDERING_CONTROL)), 500, "");
        volumeIs(44);

        advance(Duration.ofHours(2));

        assertThat(unknown()).contains("volume");
        assertThat(room().volume()).as("a read still brings the value").isEqualTo(44);
        assertThat(turns("volume", reported - 1)).isEqualTo(1);
    }

    @Test
    void aSpeakerThatGrantsButSendsNothingIsNeverStoodBy() {
        start();
        advance(Duration.ofMinutes(2));
        int reported = sink.reports().size();
        volumeIs(44);

        advance(Duration.ofHours(1));

        assertThat(home().eventsSilent()).isTrue();
        assertThat(unknown()).contains("volume", "playback", "members");
        assertThat(room().volume()).isEqualTo(44);
        assertThat(turns("volume", reported - 1)).isZero();
    }

    @Test
    void aSubscriptionRefusedFromTheStartIsSilentAndUnknownThroughout() {
        for (EventService service : EventService.values()) {
            speaker.fail(FakeSpeaker.subscribe(GenaClient.path(service)), 500, "");
        }
        start();
        int reported = sink.reports().size();

        advance(Duration.ofHours(1));

        assertThat(home().eventsSilent()).isTrue();
        assertThat(unknown()).contains("volume", "playback", "members");
        assertThat(turns("volume", reported - 1)).isZero();
        assertThat(turns("members", reported - 1)).isZero();
        assertThat(home().unknown().names()).as("silence is known with no subscription at all")
            .doesNotContain("eventsSilent");
        assertThat(link.browsedUnderALiveSubscription()).as("no subscription to hear them on").isFalse();
    }

    @Test
    void aTopologyEventWhoseReadFailsLeavesTheMembersUnknownUntilOneSucceeds() {
        start();
        firstEvents();
        speaker.fail("GetZoneGroupState", 500, "");

        event(EventService.ZONE_GROUP_TOPOLOGY, 1);

        assertThat(unknown()).contains("members", "coordinator");
        speaker.answer("GetZoneGroupState", ZoneXml.answer(Map.of(1, speaker.address().getPort()), 1));
        event(EventService.ZONE_GROUP_TOPOLOGY, 2);
        assertThat(unknown()).doesNotContain("members", "coordinator");
    }
}
