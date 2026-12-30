package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What the link itself does with a player gone silent and with an overtaken read (ADR-0045). */
class SourceRowsLinkTest {

    private LinkRig rig;
    private LinkKey av;

    @BeforeEach
    void start() {
        rig = new LinkRig(1, 2);
        av = new LinkKey(rig.player(1), EventService.AV_TRANSPORT);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    @Test
    void aPlayerThatStopsAnsweringLosesWhatItPlaysAndItsSoundAndIsTold() {
        LinkSettings settings = new LinkSettings("", Optional.empty(), target -> Optional.empty(),
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), List.of(), TestTimings.normal(),
            TestPatience.SOCKET, Optional.empty());
        ManualClock clock = new ManualClock();
        LinkCore core = new LinkCore(settings, new LinkClocks(clock, clock.ticker()), new ManualScheduler(clock),
            Runnable::run, SpeakerEndpointPolicy.production(), () -> null, () -> null);
        core.hub.add(rig.heard);
        PlayerId player = rig.player(1);
        core.health.track(player);
        core.health.reachable(player, core.health.mark(player));
        // another stays usable, so nothing of the household's is lost with this one
        core.health.track(rig.player(2));
        core.health.reachable(rig.player(2), core.health.mark(rig.player(2)));
        assertThat(rig.heard.marks).as("an answer loses nothing").isEmpty();
        rig.heard.statuses.clear();

        core.health.hardFailure(player, core.health.mark(player));

        assertThat(rig.heard.marks).containsExactly("lost AV_TRANSPORT", "lost RENDERING_CONTROL");
        assertThat(rig.heard.statuses).containsExactly(player);

        // and so does going silent to two checks in a row, which is offline by another road
        core.health.reachable(player, core.health.mark(player));
        rig.heard.marks.clear();
        core.health.silent(player, core.health.mark(player));
        assertThat(rig.heard.marks).as("one silent check changes nothing").isEmpty();
        clock.advance(PlayerHealth.SILENCE_APART);
        core.health.silent(player, core.health.mark(player));
        assertThat(rig.heard.marks).containsExactly("lost AV_TRANSPORT", "lost RENDERING_CONTROL");
    }

    @Test
    void theLinkReadsAgainAfterAWaitWhenAnEventOvertookTheReadOfALostSource() throws Exception {
        LinkSettings settings = new LinkSettings("", Optional.empty(), target -> Optional.empty(),
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), List.of(), TestTimings.normal(),
            TestPatience.SOCKET, Optional.empty());
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        LinkCore core = new LinkCore(settings, new LinkClocks(clock, clock.ticker()), waits, Runnable::run,
            SpeakerEndpointPolicy.production(), () -> null, () -> null);
        core.cache.offer(rig.cache.current().orElseThrow());
        core.health.track(av.player());
        core.health.reachable(av.player(), core.health.mark(av.player()));
        core.sources.lost(av);
        CountDownLatch gate = rig.speaker(1).gate();
        rig.speaker(1).always("GetTransportInfo",
            new Held(gate, new Answer(200, Fixtures.text("soap/transport-info.xml"), Map.of())));
        CompletableFuture<Void> running = CompletableFuture.runAsync(() -> core.reads.request(av));
        rig.speaker(1).awaitRequest();
        synchronized (core.applied.lock(av)) {
            core.applied.bump(av);
        }
        gate.countDown();
        running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        rig.speaker(1).answer("GetTransportInfo", Fixtures.text("soap/transport-info.xml"));
        int before = rig.count("GetTransportInfo");

        waits.advance(TestTimings.normal().subscribeBackoffMin());

        assertThat(rig.count("GetTransportInfo")).isEqualTo(before + 1);
    }
}
