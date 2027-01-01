package org.gregochr.home.sonos.upnp.link;

import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import java.util.Optional;
import java.util.List;
import java.util.ArrayList;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.upnp.LastChangeParser;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FullReadsTest {

    private LinkRig rig;
    private FullReads reads;
    private LinkKey av;
    private LinkKey rc;

    @BeforeEach
    void start() {
        rig = new LinkRig(1, 2);
        reads = new FullReads(rig.transport, rig.hub, rig.applied, rig.told, rig.sources,
            rig.ticker, TestPatience.SOCKET, LinkRig.atOnce(key -> { }));
        av = new LinkKey(rig.player(1), EventService.AV_TRANSPORT);
        rc = new LinkKey(rig.player(1), EventService.RENDERING_CONTROL);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    @Test
    void anAvTransportReadReportsTheStateTheMediaAndTheTrack() {
        reads.read(av);
        assertThat(rig.heard.reports).hasSize(1);
        PlayerReport report = rig.heard.reports.get(0);
        assertThat(report.transport()).isEqualTo(TransportState.PLAYING);
        assertThat(report.avTransportUri()).startsWith("x-rincon-queue");
        assertThat(report.currentTrackUri())
            .isEqualTo("x-sonos-http:track%3a0000000000000000.mp3?sid=204&flags=8224&sn=1");
        assertThat(report.track()).isNotEqualTo(TrackState.ABSENT);
        assertThat(report.volume()).isNull();
        assertThat(rig.told.transport(rig.player(1))).isEqualTo(TransportState.PLAYING);
        assertThat(rig.count("GetTransportInfo")).isEqualTo(1);
        assertThat(rig.count("GetMediaInfo")).isEqualTo(1);
        assertThat(rig.count("GetPositionInfo")).isEqualTo(1);
    }

    @Test
    void aRenderingControlReadReportsVolumeMuteAndFixedOutput() {
        reads.read(rc);
        PlayerReport report = rig.heard.reports.get(0);
        assertThat(report.volume()).isEqualTo(25);
        assertThat(report.muted()).isTrue();
        assertThat(report.fixedVolume()).isFalse();
        assertThat(report.transport()).isNull();
        assertThat(rig.told.volume(rig.player(1))).isEqualTo(25);
    }

    @Test
    void aTopologyReadPublishesThroughTheCacheAndReportsNothing() {
        reads.read(new LinkKey(rig.player(1), EventService.ZONE_GROUP_TOPOLOGY));
        assertThat(rig.heard.topologies).hasSize(2);
        assertThat(rig.heard.reports).isEmpty();
    }

    @Test
    void aContentDirectoryReadTellsTheListenersTheFavouritesMayHaveChanged() {
        reads.read(new LinkKey(rig.player(1), EventService.CONTENT_DIRECTORY));
        assertThat(rig.heard.favourites.get()).isEqualTo(1);
        assertThat(rig.heard.reports).isEmpty();
        assertThat(rig.speaker(1).requests()).isEmpty();
    }

    @Test
    void aReadWithAFailedCallReportsNothing() {
        rig.speaker(1).fail("GetMediaInfo", 500, "");
        reads.read(av);
        assertThat(rig.heard.reports).isEmpty();
        rig.speaker(1).fail("GetVolume", 500, "");
        reads.read(rc);
        assertThat(rig.heard.reports).isEmpty();
    }

    @Test
    void everyCallOfEachReadIsRequiredForItToReport() {
        for (String action : new String[] {"GetTransportInfo", "GetPositionInfo"}) {
            rig.speaker(1).fail(action, 500, "");
            reads.read(av);
            LinkRig.answerEverything(rig.speaker(1));
        }
        for (String action : new String[] {"GetMute", "GetOutputFixed"}) {
            rig.speaker(1).fail(action, 500, "");
            reads.read(rc);
            LinkRig.answerEverything(rig.speaker(1));
        }
        assertThat(rig.heard.reports).isEmpty();
    }

    @Test
    void aReadIsDiscardedIfANewerEventWasAppliedWhileItRan() throws Exception {
        CountDownLatch gate = rig.speaker(1).gate();
        rig.speaker(1).always("GetTransportInfo", new Held(gate, new Answer(200,
            org.gregochr.home.sonos.testing.Fixtures.text("soap/transport-info.xml"), Map.of())));
        CompletableFuture<Void> running = CompletableFuture.runAsync(() -> reads.read(av));
        rig.speaker(1).awaitRequest();
        rig.applied.bump(av);
        gate.countDown();
        running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        assertThat(rig.heard.reports).isEmpty();
        assertThat(rig.told.transport(rig.player(1))).isNull();
    }

    @Test
    void aReadIsNotDiscardedByAnEventOfAnotherService() {
        rig.applied.bump(rc);
        reads.read(av);
        assertThat(rig.heard.reports).hasSize(1);
    }

    @Test
    void anEventCannotSlipInBetweenAReadsCheckAndItsReport() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        rig.hub.add(new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
                // not of interest
            }

            @Override
            public void favouritesChanged() {
                // not of interest
            }

            @Override
            public void statusChanged(PlayerId player) {
                // not of interest
            }

            @Override
            public void householdChanged() {
                // not of interest
            }

            @Override
            public void playerReport(PlayerId player, PlayerReport report) {
                if (first.getAndSet(false)) {
                    inside.countDown();
                    awaitQuietly(release);
                }
            }
        });
        EventProcessor processor = new EventProcessor(new LastChangeParser(new TransportStates()), rig.hub,
            rig.applied, rig.told, rig.sources, key -> { });
        CompletableFuture<Void> running = CompletableFuture.runAsync(() -> reads.read(av));
        assertThat(inside.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();
        Thread event = Thread.ofVirtual().start(() -> processor.handle(av,
            new Lane.Event("uuid:FAKE-SID-1", 1, Fixtures.text("propertyset/propertyset-lastchange.xml"))));
        Eventually.await("the event to wait for the read", () -> event.getState() == Thread.State.BLOCKED);
        assertThat(rig.heard.reports).hasSize(1);
        release.countDown();
        running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        Bounded.join(event, TestPatience.NETWORK);
        assertThat(rig.heard.reports).hasSize(2);
        assertThat(rig.heard.reports.get(0).avTransportUri()).startsWith("x-rincon-queue");
        assertThat(rig.applied.get(av)).isEqualTo(1);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** A player that has left is not read: the anchor is asked in its place, and nothing is retried as well. */
    @ParameterizedTest
    @CsvSource({"true,1,0", "false,0,1"})
    void aGroupingOwedByAPlayerThatHasLeftIsAskedOfTheAnchorElseTriedAgainLater(boolean anchored, int asks,
            int retries) {
        List<LinkKey> asked = new ArrayList<>();
        List<LinkKey> later = new ArrayList<>();
        rig.sources.asks(asked::add);
        rig.sources.anchor(() -> anchored ? Optional.of(rig.player(1)) : Optional.empty());
        LinkKey gone = new LinkKey(FakeIds.player(9), EventService.ZONE_GROUP_TOPOLOGY);
        rig.sources.lost(gone);
        asked.clear();

        new FullReads(rig.transport, rig.hub, rig.applied, rig.told, rig.sources, rig.ticker, TestPatience.SOCKET,
            LinkRig.atOnce(later::add)).read(gone);

        assertThat(asked).hasSize(asks);
        assertThat(later).hasSize(retries);
    }
}
