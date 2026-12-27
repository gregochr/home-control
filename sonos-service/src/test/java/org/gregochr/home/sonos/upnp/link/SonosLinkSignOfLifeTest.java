package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.junit.jupiter.api.Test;

/** The link's own wiring of a discovery reply to a check, on a manual clock against a fake speaker. */
class SonosLinkSignOfLifeTest {

    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final FakeSsdpChannel channel = new FakeSsdpChannel(clock);

    private void replyAt(FakeSpeaker speaker, Duration offset) {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        channel.reply(offset, loopback, Fixtures.text("ssdp/reply.txt")
            .replace("@LOCATION@", "http://" + loopback.getHostAddress() + ":" + speaker.address().getPort()
                + "/xml/device_description.xml")
            .replace("@PLAYER@", FakeIds.PLAYER_1).replace("@HOUSEHOLD@", FakeIds.HOUSEHOLD_1));
    }

    private static void answering(FakeSpeaker speaker) {
        speaker.answer("GetHouseholdID", SoapAnswers.response("GetHouseholdID", "DeviceProperties",
            "<CurrentHouseholdID>" + FakeIds.HOUSEHOLD_1 + "</CurrentHouseholdID>"));
        speaker.answer("GetZoneGroupState", ZoneXml.answer(Map.of(1, speaker.address().getPort()), 1));
        for (EventService service : EventService.values()) {
            speaker.always(FakeSpeaker.subscribe(GenaClient.path(service)), granted("uuid:FAKE-SID-1", 1800));
            speaker.always(FakeSpeaker.unsubscribe(GenaClient.path(service)), new FakeSpeaker.Answer(200, ""));
        }
    }

    private SonosLink link(FakeSpeaker speaker) {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LinkSettings settings = new LinkSettings("", Optional.of(loopback), target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), List.of(), TestTimings.normal(), TestPatience.SOCKET,
            Optional.empty());
        return SonosLink.create(settings, new LinkClocks(clock, clock.ticker()), scheduler, Runnable::run, channel,
            new SpeakerAddresses(), address -> address.getPort() == speaker.address().getPort());
    }

    /**
     * While no player is online a search runs, and the player its reply names is checked as soon as the reply is
     * heard, before the search has confirmed anything.
     */
    @Test
    void aSearchReplyNamingAnOfflinePlayerHasItCheckedAtOnce() {
        try (FakeSpeaker speaker = FakeSpeaker.start()) {
            answering(speaker);
            replyAt(speaker, Duration.ofMillis(100));
            SonosLink link = link(speaker);
            try {
                Instant beginning = clock.instant();
                link.start();
                PlayerId player = FakeIds.player(1);
                for (String action : List.of("Pause", "GetTransportInfo", "GetVolume", "GetMute")) {
                    speaker.always(action, new FakeSpeaker.Reset());
                }
                scheduler.advance(Duration.ofSeconds(5));
                link.transport().pause(player, Deadline.after(clock.ticker(), TestPatience.SOCKET));
                // To a second short of the first tick, at 60 s, which searches again because no player is online.
                scheduler.advance(Duration.ofSeconds(59).minus(Duration.between(beginning, clock.instant())));
                assertThat(link.transport().status(player).online()).isFalse();
                speaker.answer("GetTransportInfo", Fixtures.text("soap/transport-info.xml"));
                speaker.answer("GetVolume", Fixtures.text("soap/volume.xml"));
                speaker.answer("GetMute", Fixtures.text("soap/mute.xml"));
                replyAt(speaker, Duration.ofSeconds(60).plusMillis(100));
                int before = speaker.requests().size();

                scheduler.advance(Duration.ofSeconds(1));

                List<String> since = speaker.requests().stream().skip(before).map(FakeSpeaker.Recorded::soapAction)
                    .filter(action -> action != null).toList();
                assertThat(since).isNotEmpty();
                assertThat(since.get(0)).containsAnyOf("#GetTransportInfo", "#GetVolume", "#GetMute");
            } finally {
                link.close();
            }
        }
    }

    /** Long past the quick checks, the probe goes on visiting an offline player, and finds it when it is back. */
    @Test
    void anOfflinePlayerIsStillProbedAfterTheQuickChecksAndComesBackWhenItAnswers() {
        try (FakeSpeaker speaker = FakeSpeaker.start()) {
            answering(speaker);
            replyAt(speaker, Duration.ofMillis(100));
            SonosLink link = link(speaker);
            try {
                link.start();
                PlayerId player = FakeIds.player(1);
                // The pause cannot connect. The checks are answered, but with nothing usable, which never sets it
                // online. (Not by dropping their connections: the fake speaker's server takes only so many of those.)
                speaker.always("Pause", new FakeSpeaker.Reset());
                for (String action : List.of("GetTransportInfo", "GetVolume", "GetMute")) {
                    speaker.fail(action, 500, "");
                }
                scheduler.advance(Duration.ofSeconds(5));
                link.transport().pause(player, Deadline.after(clock.ticker(), TestPatience.SOCKET));
                scheduler.advance(Duration.ofMinutes(5));
                long probes = seen(speaker, "#GetMute");
                scheduler.advance(TestTimings.normal().probePeriod());
                assertThat(seen(speaker, "#GetMute")).isGreaterThan(probes);
                assertThat(link.transport().status(player).online()).isFalse();
                for (String action : List.of("GetTransportInfo", "GetVolume", "GetMute")) {
                    speaker.always(action, new FakeSpeaker.Answer(200, Fixtures.text(
                        "soap/" + Map.of("GetTransportInfo", "transport-info", "GetVolume", "volume",
                            "GetMute", "mute").get(action) + ".xml")));
                }

                scheduler.advance(TestTimings.normal().probePeriod());

                assertThat(link.transport().status(player).online()).isTrue();
            } finally {
                link.close();
            }
        }
    }

    private static long seen(FakeSpeaker speaker, String action) {
        return speaker.requests().stream().map(FakeSpeaker.Recorded::soapAction)
            .filter(soap -> soap != null && soap.contains(action)).count();
    }
}
