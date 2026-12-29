package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.FavouritesCache;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.room.StateLock;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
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
        assertThat(rig.heard.marks).as("an answer loses nothing").isEmpty();
        rig.heard.statuses.clear();

        core.health.hardFailure(player, core.health.mark(player));

        assertThat(rig.heard.marks).containsExactly("lost AV_TRANSPORT", "lost RENDERING_CONTROL");
        assertThat(rig.heard.statuses).containsExactly(player);

        // and so does going silent to two checks in a row, which is offline by another road
        core.health.reachable(player, core.health.mark(player));
        rig.heard.marks.clear();
        core.health.silent(player, core.health.mark(player));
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

    /** A link whose two players have both answered, so that the first is the anchor. */
    private LinkCore core(ManualClock clock, ManualScheduler waits) {
        LinkSettings settings = new LinkSettings("", Optional.empty(), target -> Optional.empty(),
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), List.of(), TestTimings.normal(),
            TestPatience.SOCKET, Optional.empty());
        LinkCore core = new LinkCore(settings, new LinkClocks(clock, clock.ticker()), waits, Runnable::run,
            SpeakerEndpointPolicy.production(), () -> null, () -> null);
        for (int number = 1; number <= 2; number++) {
            core.health.track(rig.player(number));
            core.health.reachable(rig.player(number), core.health.mark(rig.player(number)));
        }
        return core;
    }

    @Test
    void aFavouritesListNotReadWhileItsSubscriptionIsLiveIsAskedForAgain() {
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        LinkCore core = core(clock, waits);
        RecordingReports reports = new RecordingReports();
        RoomStates states = new RoomStates(new FakeSonos(), reports, TestSettings.defaults(), StateLock.plain());
        Favourite radio = new Favourite("FV:2/1", "Invented Radio", FavouriteType.INSTANT_PLAY, "x-fake:one", "",
            "", "", null);
        Deque<CallResult<List<Favourite>>> answers = new ArrayDeque<>();
        answers.add(new CallResult.Unreachable<>(Reason.CONNECT_REFUSED, Step.BROWSE));
        answers.add(new CallResult.Ok<>(List.of(radio)));
        core.hub.add(states);
        core.hub.add(new FavouritesCache(Runnable::run, deadline -> answers.remove(), clock.ticker(),
            TestPatience.SOCKET, () -> core.favouritesReading(states.favourites().reading(core::favouritesLive))));
        states.start();
        core.cache.offer(rig.cache.current().orElseThrow());
        assertThat(answers).as("the first read, at the first topology, failed").hasSize(1);

        waits.advance(TestTimings.normal().subscribeBackoffMin());

        assertThat(answers).isEmpty();
        core.hub.playerReport(rig.player(1), new PlayerReport(TransportState.PLAYING, radio.uri(), SourceKind.RADIO,
            "", null, null, TrackState.CLEARED, null, null, null));
        RoomState room = (RoomState) reports.latest().get(SonosKinds.room(ResourceKey.of("room_1")));
        assertThat(room.favourite()).isEqualTo("invented_radio");
        assertThat(room.unknown().names()).doesNotContain("favourite");
    }

    @Test
    void aPlayerThatHasLeftTheTopologyIsForgotten() {
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        LinkCore core = core(clock, waits);
        Topology before = rig.cache.current().orElseThrow();
        core.cache.offer(before);
        LinkKey gone = new LinkKey(rig.player(2), EventService.AV_TRANSPORT);
        core.sources.lost(gone);
        core.cache.offer(Topologies.of(1000, 1));
        core.reads.request(gone);
        // were a read still waiting for it, it would be made once the player is named again
        core.cache.offer(new Topology(before.players(), before.groups(), List.of(), List.of(), 2000));
        waits.advance(TestTimings.normal().subscribeBackoffMin());

        assertThat(rig.count("GetTransportInfo")).isZero();
    }
}
