package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The whole link over one fake speaker: found by SSDP, its topology read, subscribed to, probed and shut down. */
class SonosLinkTest {

    private static final String DESCRIPTION = "/xml/device_description.xml";

    private FakeSpeaker speaker;
    private final ManualClock clock = new ManualClock();
    private ManualScheduler scheduler;
    private FakeSsdpChannel channel;
    private SonosLink link;
    private final LinkRig.Heard heard = new LinkRig.Heard();

    @BeforeEach
    void start() {
        speaker = FakeSpeaker.start();
        scheduler = new ManualScheduler(clock);
        channel = new FakeSsdpChannel(clock);
        speaker.answer("GetHouseholdID", SoapAnswers.response("GetHouseholdID", "DeviceProperties",
            "<CurrentHouseholdID>" + FakeIds.HOUSEHOLD_1 + "</CurrentHouseholdID>"));
        speaker.answer("GetZoneGroupState", ZoneXml.answer(Map.of(1, speaker.address().getPort()), 1));
        speaker.answer("GetTransportInfo", SoapAnswers.response("GetTransportInfo", "AVTransport",
            "<CurrentTransportState>PLAYING</CurrentTransportState>"
                + "<CurrentTransportStatus>OK</CurrentTransportStatus><CurrentSpeed>1</CurrentSpeed>"));
        for (EventService service : EventService.values()) {
            speaker.always(FakeSpeaker.subscribe(GenaClient.path(service)), granted("uuid:FAKE-SID-1", 1800));
            speaker.always(FakeSpeaker.unsubscribe(GenaClient.path(service)), new FakeSpeaker.Answer(200, ""));
        }
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LinkSettings settings = new LinkSettings("", Optional.of(loopback), target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), List.of(), TestTimings.normal(), TestPatience.NETWORK);
        int port = speaker.address().getPort();
        channel.reply(Duration.ofMillis(100), loopback, Fixtures.text("ssdp/reply.txt")
            .replace("@LOCATION@", "http://" + loopback.getHostAddress() + ":" + port + DESCRIPTION)
            .replace("@PLAYER@", FakeIds.PLAYER_1).replace("@HOUSEHOLD@", FakeIds.HOUSEHOLD_1));
        link = SonosLink.create(settings, clock, scheduler, Runnable::run, channel, new SpeakerAddresses(),
            address -> address.getPort() == port);
        link.transport().addListener(heard);
    }

    @AfterEach
    void stop() {
        link.close();
        speaker.close();
    }

    @Test
    void startingFindsTheHouseholdReadsItsTopologyAndSubscribesToTheOnlinePlayer() {
        link.start();
        assertThat(heard.topologies).isNotEmpty();
        assertThat(heard.households.get()).isPositive();
        assertThat(link.eventPort()).isPositive();
        assertThat(link.listenerLiveness()).isEqualTo(Liveness.OK);
        scheduler.advance(Duration.ofSeconds(60));
        assertThat(link.linkLiveness()).isEqualTo(Liveness.OK);
        assertThat(speaker.requests()).extracting(FakeSpeaker.Recorded::method).contains("SUBSCRIBE");
    }

    @Test
    void theProbeAndReconciliationRunOnTheirPeriodsUntilSchedulingStops() {
        link.start();
        assertThat(scheduler.pendingTasks()).isPositive();
        scheduler.advance(Duration.ofMinutes(5));
        assertThat(speaker.requests()).isNotEmpty();
        link.stopScheduling();
        // Nothing scheduled runs any more: not the probe, not the rediscovery, and not the spread reads of a sweep.
        int seen = speaker.requests().size();
        scheduler.advance(Duration.ofMinutes(15));
        assertThat(speaker.requests()).hasSize(seen);
    }

    @Test
    void schedulingStoppedWhileASweepsReadsArePendingStopsThemToo() {
        link.start();
        // The first sweep fires at the end of the reconciliation period and spreads its reads over the next one.
        scheduler.advance(Duration.ofMinutes(5));
        assertThat(scheduler.pendingTasks()).isGreaterThanOrEqualTo(2);
        link.stopScheduling();
        int seen = speaker.requests().size();
        scheduler.advance(Duration.ofMinutes(15));
        assertThat(speaker.requests()).hasSize(seen);
    }

    @Test
    void aBootstrapAndARecoveryThatHaveBeenStoppedDoNothingWhenKickedAgain() {
        speaker.close();
        link.close();
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LinkSettings settings = new LinkSettings("", Optional.of(loopback), target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), List.of(), TestTimings.normal(), TestPatience.NETWORK);
        FakeSsdpChannel silent = new FakeSsdpChannel(clock);
        link = SonosLink.create(settings, clock, scheduler, Runnable::run, silent, new SpeakerAddresses(),
            address -> false);
        link.stopScheduling();
        link.start();
        scheduler.advance(Duration.ofMinutes(15));
        assertThat(heard.topologies).isEmpty();
        assertThat(silent.sendOffsets()).isEmpty();
    }

    @Test
    void shuttingDownInStepsUnsubscribesThenStopsTheListener() {
        link.start();
        scheduler.advance(Duration.ofSeconds(60));
        Eventually.await("a subscription", () -> speaker.requests().stream()
            .anyMatch(request -> request.method().equals("SUBSCRIBE")));
        link.stopScheduling();
        link.unsubscribeAll();
        assertThat(speaker.requests()).extracting(FakeSpeaker.Recorded::method).contains("UNSUBSCRIBE");
        assertThat(link.listenerLiveness()).isEqualTo(Liveness.OK);
        link.stopListener();
        assertThat(link.listenerLiveness().healthy()).isFalse();
        link.close();
    }

    @Test
    void whenNothingIsFoundTheLinkStillStartsAndKeepsLooking() {
        speaker.close();
        link.close();
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LinkSettings settings = new LinkSettings("", Optional.of(loopback), target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), List.of(), TestTimings.normal(), TestPatience.NETWORK);
        link = SonosLink.create(settings, clock, scheduler, Runnable::run, new FakeSsdpChannel(clock),
            new SpeakerAddresses(), address -> false);
        link.start();
        assertThat(heard.topologies).isEmpty();
        scheduler.advance(Duration.ofSeconds(60));
        assertThat(link.linkLiveness()).isEqualTo(Liveness.OK);
    }

    @Test
    void theTransportReportsTheHouseholdAndDeviceStatusAndAsksTheAnchorForFavourites() {
        link.start();
        assertThat(link.transport().household().playersFound()).isEqualTo(1);
        assertThat(link.transport().household().eventingOff()).isFalse();
        assertThat(link.transport().status().players()).isEqualTo(1);
        assertThat(link.transport().status().online()).isEqualTo(1);
        assertThat(link.transport().favourites(clock.instant().plusSeconds(5))).isNotNull();
    }

    @Test
    void aCallThatCannotReachTheSpeakerAsksForTheTopologyToBeReadAgain() {
        link.start();
        speaker.close();
        assertThat(link.transport().transportInfo(FakeIds.player(1), clock.instant().plusSeconds(5)))
            .isInstanceOf(CallResult.Unreachable.class);
    }
}
