package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Without events a read of the grouping that fails is a loss, whoever is the anchor by then (ADR-0045). */
class HouseholdReadFailedTest {

    private final LinkRig rig = new LinkRig(1, 2);

    @AfterEach
    void stop() {
        rig.close();
    }

    @Test
    void theReadOfAnAnchorJustGoneIsALossAndTheAnchorOfTheTimeIsAskedAfterTheUsualWait() {
        LinkSettings settings = new LinkSettings("", Optional.empty(), target -> Optional.empty(),
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), List.of(), TestTimings.normal(),
            TestPatience.SOCKET, Optional.empty());
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        LinkCore core = new LinkCore(settings, new LinkClocks(clock, clock.ticker()), waits, Runnable::run,
            SpeakerEndpointPolicy.production(), () -> null, () -> null);
        core.cache.offer(rig.cache.current().orElseThrow());
        // the anchor is the speaker whose hashed id sorts first; the other was it, and has just gone
        int anchor = rig.player(1).hashed().compareTo(rig.player(2).hashed()) < 0 ? 1 : 2;
        int gone = 3 - anchor;
        core.health.track(rig.player(anchor));
        core.health.reachable(rig.player(anchor), core.health.mark(rig.player(anchor)));
        rig.speaker(gone).always("GetZoneGroupState", new Answer(500, "", Map.of()));
        rig.speaker(anchor).always("GetZoneGroupState", new Answer(200, ZoneXml.answer(Map.of(
            1, rig.speaker(1).address().getPort(), 2, rig.speaker(2).address().getPort()), 1, 2), Map.of()));
        LinkKey asked = new LinkKey(rig.player(gone), EventService.ZONE_GROUP_TOPOLOGY);

        core.reads.request(asked);

        assertThat(core.sources.unheard(asked)).isTrue();
        int before = rig.count("GetZoneGroupState");
        waits.advance(TestTimings.normal().subscribeBackoffMin());
        assertThat(rig.count("GetZoneGroupState")).isEqualTo(before + 1);
        assertThat(core.sources.unheard(asked)).isFalse();
    }
}
