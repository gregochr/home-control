package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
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
        reads = new FullReads(rig.transport, rig.hub, rig.applied, rig.told, rig.clock, TestPatience.NETWORK);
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
        assertThat(report.currentTrackUri()).isNotNull();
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
}
